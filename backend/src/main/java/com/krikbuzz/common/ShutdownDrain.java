package com.krikbuzz.common;

import java.time.Duration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.availability.AvailabilityChangeEvent;
import org.springframework.boot.availability.ReadinessState;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * Drains traffic before the web server starts its graceful shutdown.
 *
 * <p>On SIGTERM this is the first lifecycle bean to stop (highest phase). It flips readiness
 * to REFUSING_TRAFFIC, so /actuator/health/readiness answers 503, then keeps serving
 * normally for {@code krikbuzz.shutdown-drain}. Caddy health-checks readiness every 2 s, so
 * within that window it stops routing new requests here and sends them to the other
 * instance. Only then does Spring stop accepting connections. Result: a rolling deploy
 * drops no requests.
 */
@Component
public class ShutdownDrain implements SmartLifecycle {

	private static final Logger log = LoggerFactory.getLogger(ShutdownDrain.class);

	private final ApplicationEventPublisher events;
	private final Duration drain;
	private volatile boolean running;
	private volatile boolean stoppedBefore;

	public ShutdownDrain(ApplicationEventPublisher events, @Value("${krikbuzz.shutdown-drain:6s}") Duration drain) {
		this.events = events;
		this.drain = drain;
	}

	/**
	 * On a restart after {@link #stop()} (the context's lifecycle was stopped and started again,
	 * which Spring's test context cache does when it pauses an idle context), traffic is welcome
	 * again. The first start leaves readiness to Spring Boot, which accepts once the app is ready.
	 */
	@Override
	public void start() {
		running = true;
		if (stoppedBefore) {
			AvailabilityChangeEvent.publish(events, this, ReadinessState.ACCEPTING_TRAFFIC);
		}
	}

	@Override
	public void stop() {
		running = false;
		stoppedBefore = true;
		AvailabilityChangeEvent.publish(events, this, ReadinessState.REFUSING_TRAFFIC);
		if (drain.isZero() || drain.isNegative()) {
			return;
		}
		log.info("Readiness set to REFUSING_TRAFFIC; draining for {} before shutdown", drain);
		try {
			Thread.sleep(drain);
		} catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
		}
	}

	@Override
	public boolean isRunning() {
		return running;
	}

	/** Stop before everything else, in particular before the web server's graceful shutdown. */
	@Override
	public int getPhase() {
		return Integer.MAX_VALUE;
	}

}
