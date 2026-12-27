package com.krikbuzz.common;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/**
 * A sliding-window rate limit in Redis: one sorted set per key, scored by time. The Lua script
 * trims entries older than the window, then either records this attempt or says how long until
 * the oldest one leaves the window. Atomic, so concurrent requests on any instance can never
 * let one more through than the limit.
 */
@Component
public class SlidingWindowLimiter {

	/** KEYS[1] = window key; ARGV = now ms, window ms, limit, unique member. Returns 0 or retry ms. */
	private static final RedisScript<Long> SLIDING_WINDOW = RedisScript.of("""
			local now = tonumber(ARGV[1])
			local window = tonumber(ARGV[2])
			local limit = tonumber(ARGV[3])
			redis.call('ZREMRANGEBYSCORE', KEYS[1], '-inf', now - window)
			if redis.call('ZCARD', KEYS[1]) < limit then
			  redis.call('ZADD', KEYS[1], now, ARGV[4])
			  redis.call('PEXPIRE', KEYS[1], window)
			  return 0
			end
			local oldest = redis.call('ZRANGE', KEYS[1], 0, 0, 'WITHSCORES')
			local retry = tonumber(oldest[2]) + window - now
			if retry < 1 then retry = 1 end
			return retry""", Long.class);

	private final StringRedisTemplate redis;
	private final Clock clock;

	public SlidingWindowLimiter(StringRedisTemplate redis, Clock clock) {
		this.redis = redis;
		this.clock = clock;
	}

	/** Records an attempt. @return 0 if allowed, otherwise milliseconds until one is allowed. */
	public long tryAcquire(String key, int limit, long windowMs) {
		Long retry = redis.execute(SLIDING_WINDOW, List.of(key), Long.toString(clock.millis()),
				Long.toString(windowMs), Integer.toString(limit), UUID.randomUUID().toString());
		return retry == null ? 0 : retry;
	}

}
