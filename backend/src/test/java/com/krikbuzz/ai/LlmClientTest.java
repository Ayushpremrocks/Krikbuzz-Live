package com.krikbuzz.ai;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/** Provider order, fallback, breaker and quota, with fake providers (no network). */
class LlmClientTest {

	static final LlmProperties PROPS = props(0.4);

	static LlmProperties props(double reserved) {
		return new LlmProperties(new LlmProperties.Provider("k", "g", "u", 10, 100, ""),
				new LlmProperties.Provider("k", "q", "u", 10, 100, ""), reserved, 3, Duration.ofSeconds(30),
				"highlights", Duration.ofSeconds(2), Duration.ofSeconds(3));
	}

	static class Fake implements LlmProvider {

		final String name;
		boolean configured = true;
		RuntimeException fail;
		long sleepMs;
		final List<Duration> timeouts = new ArrayList<>();

		Fake(String name) {
			this.name = name;
		}

		@Override
		public String name() {
			return name;
		}

		@Override
		public boolean configured() {
			return configured;
		}

		@Override
		public LlmProperties.Provider settings() {
			return PROPS.gemini();
		}

		@Override
		public LlmResponse call(LlmRequest request, Duration timeout) throws Exception {
			timeouts.add(timeout);
			if (sleepMs > 0) {
				Thread.sleep(sleepMs);
			}
			if (fail != null) {
				throw fail;
			}
			return new LlmResponse(name, "line from " + name, null);
		}
	}

	/** In-memory version of the Redis quota with the same share rule. */
	static final class MemQuota implements LlmQuota {

		final Map<String, Integer> used = new HashMap<>();
		double reserved = 0.4;

		@Override
		public boolean tryAcquire(String provider, int rpm, int dailyCap, boolean priority) {
			int n = used.getOrDefault(provider, 0);
			if (n >= RedisLlmQuota.share(rpm, priority, reserved)) {
				return false;
			}
			used.put(provider, n + 1);
			return true;
		}

		@Override
		public long usedToday(String provider) {
			return used.getOrDefault(provider, 0);
		}
	}

	final MutableClock clock = new MutableClock(0);
	final Fake gemini = new Fake("gemini");
	final Fake groq = new Fake("groq");
	final MemQuota quota = new MemQuota();
	final LlmClient client = new LlmClient(List.of(gemini, groq), quota, PROPS, clock);

	static LlmRequest req(LlmRequest.Purpose purpose) {
		return new LlmRequest(purpose, "sys", "user", null, 10, 0, Duration.ofSeconds(2));
	}

	@Test
	void usesGeminiFirst() {
		assertThat(client.call(req(LlmRequest.Purpose.ASK))).get().extracting(LlmResponse::provider).isEqualTo("gemini");
		assertThat(groq.timeouts).isEmpty();
	}

	@Test
	void fallsBackToGroqWhenGeminiFailsAndToNothingWhenBothFail() {
		gemini.fail = new LlmException("HTTP 503", 503);
		assertThat(client.call(req(LlmRequest.Purpose.ASK))).get().extracting(LlmResponse::provider).isEqualTo("groq");
		groq.fail = new LlmException("HTTP 429", 429);
		assertThat(client.call(req(LlmRequest.Purpose.ASK))).isEmpty();
	}

	@Test
	void skipsAProviderWithNoKey() {
		gemini.configured = false;
		assertThat(client.call(req(LlmRequest.Purpose.ASK))).get().extracting(LlmResponse::provider).isEqualTo("groq");
		groq.configured = false;
		assertThat(client.anyConfigured()).isFalse();
		assertThat(client.call(req(LlmRequest.Purpose.ASK))).isEmpty();
	}

	@Test
	void anOpenBreakerSkipsTheProviderWithoutCallingIt() {
		gemini.fail = new LlmException("HTTP 500", 500);
		for (int i = 0; i < 3; i++) {
			client.call(req(LlmRequest.Purpose.ASK));
		}
		int callsBefore = gemini.timeouts.size();
		assertThat(client.call(req(LlmRequest.Purpose.ASK))).get().extracting(LlmResponse::provider).isEqualTo("groq");
		assertThat(gemini.timeouts).hasSize(callsBefore);
		assertThat(client.status().getFirst().breaker()).isEqualTo(CircuitBreaker.State.OPEN);
		clock.advance(30_000);
		gemini.fail = null;
		assertThat(client.call(req(LlmRequest.Purpose.ASK))).get().extracting(LlmResponse::provider).isEqualTo("gemini");
		assertThat(client.status().getFirst().breaker()).isEqualTo(CircuitBreaker.State.CLOSED);
	}

	@Test
	void commentaryStopsAtTheUnreservedShareWhileAskStillGetsThrough() {
		// rpm 10, 40% reserved: commentary may use 6 per provider, Ask all 10.
		int commentary = 0;
		for (int i = 0; i < 20; i++) {
			if (client.call(req(LlmRequest.Purpose.COMMENTARY)).isPresent()) {
				commentary++;
			}
		}
		assertThat(commentary).isEqualTo(12);
		assertThat(client.call(req(LlmRequest.Purpose.ASK))).get().extracting(LlmResponse::provider).isEqualTo("gemini");
		assertThat(client.call(req(LlmRequest.Purpose.MODERATION))).isPresent();
	}

	@Test
	void aProviderWithAFallbackBehindItGetsTwoThirdsOfTheBudgetSoTheFallbackStillHasTime() {
		Fake slowGemini = new Fake("gemini") {
			@Override
			public LlmResponse call(LlmRequest request, Duration timeout) throws Exception {
				timeouts.add(timeout);
				clock.advance(timeout.toMillis()); // times out at exactly its budget
				throw new LlmException("timeout");
			}
		};
		LlmClient c = new LlmClient(List.of(slowGemini, groq), quota, PROPS, clock);
		assertThat(c.call(req(LlmRequest.Purpose.ASK))).get().extracting(LlmResponse::provider).isEqualTo("groq");
		assertThat(slowGemini.timeouts.getFirst()).isEqualTo(Duration.ofMillis(1333));
		assertThat(groq.timeouts.getFirst()).isEqualTo(Duration.ofMillis(667));
	}

	@Test
	void theLastConfiguredProviderGetsAllThatIsLeft() {
		groq.configured = false;
		client.call(req(LlmRequest.Purpose.ASK));
		assertThat(gemini.timeouts.getFirst()).isEqualTo(Duration.ofSeconds(2));
	}

	@Test
	void statusShowsModelsAndCountsButNeverKeys() {
		client.call(req(LlmRequest.Purpose.ASK));
		assertThat(client.statusView().toString()).doesNotContain("apiKey").contains("gemini");
		assertThat(client.status().getFirst().ok()).isEqualTo(1);
	}

}
