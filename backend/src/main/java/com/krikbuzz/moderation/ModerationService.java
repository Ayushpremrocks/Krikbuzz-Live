package com.krikbuzz.moderation;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/**
 * Local filter first; only if it passes, the LLM, with a short timeout. If the LLM is missing,
 * slow, failing or unsure, the local filter's decision stands, so chat never waits on it.
 */
@Service
public class ModerationService {

	public enum Source {
		LOCAL, LLM
	}

	public record Decision(boolean blocked, Source source, String category) {
	}

	private static final Logger log = LoggerFactory.getLogger(ModerationService.class);

	private final LocalModerationFilter local;
	private final ObjectProvider<LlmModerator> llm;
	private final Duration timeout;

	public ModerationService(LocalModerationFilter local, ObjectProvider<LlmModerator> llm,
			@Value("${krikbuzz.moderation.llm-timeout:2500ms}") Duration timeout) {
		this.local = local;
		this.llm = llm;
		this.timeout = timeout;
	}

	public Decision check(String text) {
		LocalModerationFilter.Verdict v = local.check(text);
		if (v.blocked()) {
			return new Decision(true, Source.LOCAL, v.category());
		}
		LlmModerator model = llm.getIfAvailable();
		if (model == null) {
			return new Decision(false, Source.LOCAL, null);
		}
		CompletableFuture<Optional<Boolean>> call = CompletableFuture.supplyAsync(() -> model.isAbusive(text),
				r -> Thread.ofVirtual().name("moderation-llm").start(r));
		try {
			Optional<Boolean> abusive = call.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
			if (abusive.orElse(false)) {
				return new Decision(true, Source.LLM, "abuse");
			}
			return new Decision(false, abusive.isPresent() ? Source.LLM : Source.LOCAL, null);
		}
		catch (TimeoutException ex) {
			call.cancel(true);
			log.debug("LLM moderation timed out after {}; local filter decides", timeout);
		}
		catch (ExecutionException ex) {
			log.warn("LLM moderation failed; local filter decides: {}", ex.getCause().toString());
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
		}
		return new Decision(false, Source.LOCAL, null);
	}

}
