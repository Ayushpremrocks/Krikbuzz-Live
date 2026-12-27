package com.krikbuzz.chat;

import org.springframework.stereotype.Component;

import com.krikbuzz.common.SlidingWindowLimiter;

/** 5 messages per 10 s per user per match, as a Redis sliding window ({@link SlidingWindowLimiter}). */
@Component
public class ChatRateLimiter {

	public static final int LIMIT = 5;
	public static final long WINDOW_MS = 10_000;

	private final SlidingWindowLimiter limiter;

	public ChatRateLimiter(SlidingWindowLimiter limiter) {
		this.limiter = limiter;
	}

	static String key(String matchId, long userId) {
		return "krikbuzz:chat:rate:" + matchId + ":" + userId;
	}

	/** Records an attempt. @return 0 if allowed, otherwise milliseconds until one is allowed. */
	public long tryAcquire(String matchId, long userId) {
		return limiter.tryAcquire(key(matchId, userId), LIMIT, WINDOW_MS);
	}

}
