package com.krikbuzz.ai;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.junit.jupiter.api.Test;

class CircuitBreakerTest {

	private final MutableClock clock = new MutableClock(1_000);
	private final CircuitBreaker breaker = new CircuitBreaker(3, Duration.ofSeconds(30), clock);

	@Test
	void opensAfterThreeFailuresInARowAndSkipsCallsWhileOpen() {
		breaker.failure();
		breaker.failure();
		assertThat(breaker.tryAcquire()).isTrue();
		breaker.failure();
		assertThat(breaker.state()).isEqualTo(CircuitBreaker.State.OPEN);
		assertThat(breaker.tryAcquire()).isFalse();
	}

	@Test
	void aSuccessResetsTheFailureCount() {
		breaker.failure();
		breaker.failure();
		breaker.success();
		breaker.failure();
		breaker.failure();
		assertThat(breaker.state()).isEqualTo(CircuitBreaker.State.CLOSED);
	}

	@Test
	void afterTheOpenPeriodLetsExactlyOneTrialThroughThenClosesOnSuccess() {
		for (int i = 0; i < 3; i++) {
			breaker.failure();
		}
		clock.advance(30_000);
		assertThat(breaker.state()).isEqualTo(CircuitBreaker.State.HALF_OPEN);
		assertThat(breaker.tryAcquire()).isTrue();
		assertThat(breaker.tryAcquire()).as("second concurrent trial").isFalse();
		breaker.success();
		assertThat(breaker.state()).isEqualTo(CircuitBreaker.State.CLOSED);
		assertThat(breaker.tryAcquire()).isTrue();
	}

	@Test
	void aFailedTrialReopensForAnotherFullPeriod() {
		for (int i = 0; i < 3; i++) {
			breaker.failure();
		}
		clock.advance(30_000);
		assertThat(breaker.tryAcquire()).isTrue();
		breaker.failure();
		assertThat(breaker.tryAcquire()).isFalse();
		clock.advance(29_999);
		assertThat(breaker.tryAcquire()).isFalse();
		clock.advance(1);
		assertThat(breaker.tryAcquire()).isTrue();
	}

	@Test
	void releasingATrialThatNeverRanKeepsTheBreakerOpen() {
		for (int i = 0; i < 3; i++) {
			breaker.failure();
		}
		clock.advance(30_000);
		assertThat(breaker.tryAcquire()).isTrue();
		breaker.release();
		assertThat(breaker.state()).isEqualTo(CircuitBreaker.State.HALF_OPEN);
		assertThat(breaker.tryAcquire()).isTrue();
	}

}
