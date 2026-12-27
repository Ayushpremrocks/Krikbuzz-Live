package com.krikbuzz.moderation;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

class ModerationServiceTest {

	private final AtomicInteger llmCalls = new AtomicInteger();

	private ModerationService with(LlmModerator llm) {
		StaticListableBeanFactory beans = new StaticListableBeanFactory();
		if (llm != null) {
			beans.addBean("llm", (LlmModerator) text -> {
				llmCalls.incrementAndGet();
				return llm.isAbusive(text);
			});
		}
		return new ModerationService(new LocalModerationFilter(), beans.getBeanProvider(LlmModerator.class),
				Duration.ofMillis(300));
	}

	@Test
	void theLocalFilterBlocksFirstAndTheLlmIsNotAsked() {
		ModerationService.Decision d = with(text -> Optional.of(false)).check("bhenchod");
		assertThat(d.blocked()).isTrue();
		assertThat(d.source()).isEqualTo(ModerationService.Source.LOCAL);
		assertThat(llmCalls).hasValue(0);
	}

	@Test
	void theLlmCatchesWhatTheLocalFilterMisses() {
		ModerationService.Decision d = with(text -> Optional.of(text.contains("subtle"))).check("a subtle insult");
		assertThat(d.blocked()).isTrue();
		assertThat(d.source()).isEqualTo(ModerationService.Source.LLM);
		assertThat(with(text -> Optional.of(false)).check("great shot").blocked()).isFalse();
	}

	@Test
	void aSlowLlmTimesOutAndTheLocalFilterDecidesQuickly() {
		ModerationService service = with(text -> {
			try {
				Thread.sleep(5000);
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
			}
			return Optional.of(true);
		});
		long t0 = System.nanoTime();
		ModerationService.Decision d = service.check("great shot");
		long ms = (System.nanoTime() - t0) / 1_000_000;
		assertThat(d.blocked()).isFalse();
		assertThat(d.source()).isEqualTo(ModerationService.Source.LOCAL);
		assertThat(ms).isLessThan(1000);
		assertThat(service.check("you idiot").blocked()).as("local still blocks").isTrue();
	}

	@Test
	void aFailingOrUnsureLlmLeavesTheLocalDecision() {
		assertThat(with(text -> {
			throw new IllegalStateException("provider down");
		}).check("great shot").blocked()).isFalse();
		assertThat(with(text -> Optional.empty()).check("great shot").source()).isEqualTo(ModerationService.Source.LOCAL);
	}

	@Test
	void withNoLlmConfiguredOnlyTheLocalFilterRuns() {
		assertThat(with(null).check("great shot").blocked()).isFalse();
		assertThat(with(null).check("f*ck").blocked()).isTrue();
	}

}
