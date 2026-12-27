package com.krikbuzz.ai;

/** Shared request budget per provider (across instances). */
public interface LlmQuota {

	/**
	 * Counts one call if the budget allows it. Non-priority calls (commentary) may only use the
	 * unreserved share of the per-minute and daily limits.
	 */
	boolean tryAcquire(String provider, int rpm, int dailyCap, boolean priority);

	/** Calls counted today (for the status endpoint). */
	long usedToday(String provider);

}
