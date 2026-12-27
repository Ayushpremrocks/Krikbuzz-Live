package com.krikbuzz.ai;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/**
 * Fixed-minute and per-day counters in Redis, checked and incremented by one Lua script so
 * concurrent calls on any instance can never overshoot. Days roll over at midnight Pacific,
 * as the Gemini free tier does.
 */
@Component
public class RedisLlmQuota implements LlmQuota {

	static final ZoneId QUOTA_ZONE = ZoneId.of("America/Los_Angeles");

	/** KEYS: minute key, day key. ARGV: minute limit, day limit. Returns 1 if counted. */
	private static final RedisScript<Long> TAKE = RedisScript.of("""
			local m = tonumber(redis.call('GET', KEYS[1]) or '0')
			local d = tonumber(redis.call('GET', KEYS[2]) or '0')
			if m >= tonumber(ARGV[1]) or d >= tonumber(ARGV[2]) then return 0 end
			redis.call('INCR', KEYS[1])
			redis.call('PEXPIRE', KEYS[1], 120000)
			redis.call('INCR', KEYS[2])
			redis.call('PEXPIRE', KEYS[2], 172800000)
			return 1""", Long.class);

	private final StringRedisTemplate redis;
	private final Clock clock;
	private final double reservedShare;

	public RedisLlmQuota(StringRedisTemplate redis, Clock clock, LlmProperties props) {
		this.redis = redis;
		this.clock = clock;
		this.reservedShare = Math.clamp(props.reservedShare(), 0.0, 1.0);
	}

	private String dayKey(String provider) {
		return "krikbuzz:llm:" + provider + ":day:" + LocalDate.now(clock.withZone(QUOTA_ZONE));
	}

	static long share(int limit, boolean priority, double reserved) {
		return priority ? limit : (long) Math.floor(limit * (1 - reserved));
	}

	@Override
	public boolean tryAcquire(String provider, int rpm, int dailyCap, boolean priority) {
		String minuteKey = "krikbuzz:llm:" + provider + ":min:" + clock.millis() / 60_000;
		Long ok = redis.execute(TAKE, List.of(minuteKey, dayKey(provider)),
				Long.toString(share(rpm, priority, reservedShare)), Long.toString(share(dailyCap, priority, reservedShare)));
		return ok != null && ok == 1;
	}

	@Override
	public long usedToday(String provider) {
		String v = redis.opsForValue().get(dayKey(provider));
		return v == null ? 0 : Long.parseLong(v);
	}

}
