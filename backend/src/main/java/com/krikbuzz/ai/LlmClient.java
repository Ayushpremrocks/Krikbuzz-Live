package com.krikbuzz.ai;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * The only way to reach a model. Tries each configured provider in order (Gemini, then Groq),
 * skipping one whose breaker is open or whose quota is spent, all within the request's total
 * timeout. Empty means "use your template": callers always have a non-LLM path.
 */
@Component
public class LlmClient {

	private static final Logger log = LoggerFactory.getLogger(LlmClient.class);

	public record ProviderStatus(String name, String model, boolean configured, CircuitBreaker.State breaker,
			long usedToday, int dailyCap, long ok, long failed) {
	}

	private final class Slot {

		final LlmProvider provider;
		final CircuitBreaker breaker;
		final AtomicLong ok = new AtomicLong();
		final AtomicLong failed = new AtomicLong();

		Slot(LlmProvider provider) {
			this.provider = provider;
			this.breaker = new CircuitBreaker(props.breakerFailures(), props.breakerOpenFor(), clock);
		}
	}

	private final LlmProperties props;
	private final Clock clock;
	private final LlmQuota quota;
	private final List<Slot> slots = new ArrayList<>();

	public LlmClient(List<LlmProvider> providers, LlmQuota quota, LlmProperties props, Clock clock) {
		this.props = props;
		this.clock = clock;
		this.quota = quota;
		providers.forEach(p -> slots.add(new Slot(p)));
	}

	public boolean anyConfigured() {
		return slots.stream().anyMatch(s -> s.provider.configured());
	}

	public Optional<LlmResponse> call(LlmRequest request) {
		long deadline = clock.millis() + request.timeout().toMillis();
		for (int i = 0; i < slots.size(); i++) {
			Slot s = slots.get(i);
			LlmProvider p = s.provider;
			long left = deadline - clock.millis();
			// With a fallback still behind it, a provider gets two thirds of what is left, so a
			// slow first provider can never use up the whole budget (measured: Gemini 1-2.6 s,
			// Groq 0.2-0.5 s).
			boolean fallbackBehind = slots.subList(i + 1, slots.size()).stream().anyMatch(n -> n.provider.configured());
			long budget = fallbackBehind ? left * 2 / 3 : left;
			if (!p.configured() || left < 50) {
				continue;
			}
			if (!s.breaker.tryAcquire()) {
				continue;
			}
			LlmProperties.Provider cfg = p.settings();
			if (!quota.tryAcquire(p.name(), cfg.rpm(), cfg.dailyCap(), request.purpose().priority())) {
				s.breaker.release(); // no call made: neither a success nor a failure
				continue;
			}
			try {
				LlmResponse res = p.call(request, Duration.ofMillis(budget));
				s.breaker.success();
				s.ok.incrementAndGet();
				return Optional.of(res);
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				s.breaker.release();
				return Optional.empty();
			}
			catch (Exception ex) {
				s.breaker.failure();
				s.failed.incrementAndGet();
				log.warn("{} {} call failed: {}", p.name(), request.purpose(), describe(ex));
			}
		}
		return Optional.empty();
	}

	private static String describe(Exception ex) {
		String m = ex.getMessage();
		return ex.getClass().getSimpleName() + (m == null ? "" : ": " + (m.length() > 120 ? m.substring(0, 120) : m));
	}

	public List<ProviderStatus> status() {
		List<ProviderStatus> out = new ArrayList<>();
		for (Slot s : slots) {
			LlmProperties.Provider cfg = s.provider.settings();
			long used = 0;
			try {
				used = s.provider.configured() ? quota.usedToday(s.provider.name()) : 0;
			}
			catch (RuntimeException ex) {
				// Status is informational; Redis being briefly away must not fail it.
			}
			out.add(new ProviderStatus(s.provider.name(), cfg.model(), s.provider.configured(), s.breaker.state(),
					used, cfg.dailyCap(), s.ok.get(), s.failed.get()));
		}
		return out;
	}

	public Map<String, Object> statusView() {
		Map<String, Object> view = new LinkedHashMap<>();
		view.put("providers", status());
		view.put("fallback", "template");
		return view;
	}

}
