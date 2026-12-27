package com.krikbuzz.match;

import java.time.Duration;
import java.util.List;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import com.krikbuzz.common.KrikbuzzProperties;

/**
 * The single-writer lease for a match's simulator, held in Redis as
 * {@code SET key <instanceId> NX PX ttl}. Extend and release only succeed for the current owner
 * (compare-and-set in Lua). The lease keeps a second simulator idle; the DB fencing update is
 * what makes a stale holder's write impossible.
 * <p>
 * The simulator ties the expiry to its schedule (next ball due + grace), so a standby takes over
 * right after a crashed holder misses a ball, instead of a fixed TTL after its last renewal.
 */
@Component
public class SimulatorLease {

	private static final RedisScript<Long> RENEW = RedisScript.of("""
			if redis.call('get', KEYS[1]) == ARGV[1] then
			  return redis.call('pexpire', KEYS[1], ARGV[2])
			end
			return 0""", Long.class);

	private static final RedisScript<Long> RELEASE = RedisScript.of("""
			if redis.call('get', KEYS[1]) == ARGV[1] then
			  return redis.call('del', KEYS[1])
			end
			return 0""", Long.class);

	private final StringRedisTemplate redis;
	private final String owner;

	public SimulatorLease(StringRedisTemplate redis, KrikbuzzProperties app) {
		this.redis = redis;
		this.owner = app.instanceId();
	}

	static String key(String matchId) {
		return "krikbuzz:sim:lease:" + matchId;
	}

	public boolean tryAcquire(String matchId, long ttlMs) {
		return Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(key(matchId), owner, Duration.ofMillis(ttlMs)));
	}

	/** Sets the lease to expire {@code ttlMs} from now, only if this instance still owns it. */
	public boolean extend(String matchId, long ttlMs) {
		Long ok = redis.execute(RENEW, List.of(key(matchId)), owner, Long.toString(Math.max(1, ttlMs)));
		return ok != null && ok == 1;
	}

	public void release(String matchId) {
		redis.execute(RELEASE, List.of(key(matchId)), owner);
	}

	/** Who holds the lease right now, or null. */
	public String holder(String matchId) {
		return redis.opsForValue().get(key(matchId));
	}

	public String owner() {
		return owner;
	}

}
