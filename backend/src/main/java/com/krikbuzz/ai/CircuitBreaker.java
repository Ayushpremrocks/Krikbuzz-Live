package com.krikbuzz.ai;

import java.time.Clock;
import java.time.Duration;

/**
 * Per provider, per instance. After {@code failures} failures in a row the breaker opens and
 * the provider is skipped for {@code openFor}; then one trial call is let through (half-open).
 * A success closes it, a failure opens it again.
 */
public final class CircuitBreaker {

	public enum State {
		CLOSED, OPEN, HALF_OPEN
	}

	private final int failures;
	private final Duration openFor;
	private final Clock clock;

	private int consecutive;
	private long openUntil;
	private boolean trialInFlight;

	public CircuitBreaker(int failures, Duration openFor, Clock clock) {
		this.failures = Math.max(1, failures);
		this.openFor = openFor;
		this.clock = clock;
	}

	/** @return true if a call may go ahead now (in half-open state, only one at a time) */
	public synchronized boolean tryAcquire() {
		if (consecutive < failures) {
			return true;
		}
		if (clock.millis() < openUntil || trialInFlight) {
			return false;
		}
		trialInFlight = true;
		return true;
	}

	public synchronized void success() {
		consecutive = 0;
		trialInFlight = false;
	}

	/** The call never happened (e.g. no quota): free a half-open trial without a verdict. */
	public synchronized void release() {
		trialInFlight = false;
	}

	public synchronized void failure() {
		trialInFlight = false;
		if (++consecutive >= failures) {
			openUntil = clock.millis() + openFor.toMillis();
		}
	}

	public synchronized State state() {
		if (consecutive < failures) {
			return State.CLOSED;
		}
		return clock.millis() < openUntil ? State.OPEN : State.HALF_OPEN;
	}

}
