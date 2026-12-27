package com.krikbuzz.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.boot.availability.AvailabilityChangeEvent;
import org.springframework.boot.availability.ReadinessState;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.SmartLifecycle;

class ShutdownDrainTest {

	private final List<Object> published = new ArrayList<>();
	private final ApplicationEventPublisher events = published::add;

	@Test
	void stopRefusesTrafficThenWaitsForTheDrainPeriod() {
		ShutdownDrain drain = new ShutdownDrain(events, Duration.ofMillis(300));
		drain.start();

		long started = System.nanoTime();
		drain.stop();
		long elapsedMs = Duration.ofNanos(System.nanoTime() - started).toMillis();

		assertThat(published).singleElement()
			.isInstanceOfSatisfying(AvailabilityChangeEvent.class,
					e -> assertThat(e.getState()).isEqualTo(ReadinessState.REFUSING_TRAFFIC));
		assertThat(elapsedMs).isGreaterThanOrEqualTo(300);
		assertThat(drain.isRunning()).isFalse();
	}

	@Test
	void zeroDrainStillRefusesTrafficButReturnsImmediately() {
		ShutdownDrain drain = new ShutdownDrain(events, Duration.ZERO);
		drain.start();
		drain.stop();

		assertThat(published).hasSize(1);
	}

	@Test
	void theFirstStartLeavesReadinessToSpringBootButARestartAcceptsTrafficAgain() {
		ShutdownDrain drain = new ShutdownDrain(events, Duration.ZERO);
		drain.start();
		assertThat(published).isEmpty();
		drain.stop();
		drain.start();

		assertThat(published).hasSize(2);
		assertThat(published.get(1)).isInstanceOfSatisfying(AvailabilityChangeEvent.class,
				e -> assertThat(e.getState()).isEqualTo(ReadinessState.ACCEPTING_TRAFFIC));
		assertThat(drain.isRunning()).isTrue();
	}

	@Test
	void stopsBeforeTheWebServerGracefulShutdown() {
		// Spring Boot's web server graceful-shutdown lifecycle uses a phase below
		// SmartLifecycle.DEFAULT_PHASE; higher phases stop first.
		assertThat(new ShutdownDrain(events, Duration.ZERO).getPhase()).isGreaterThanOrEqualTo(SmartLifecycle.DEFAULT_PHASE);
	}

}
