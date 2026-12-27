package com.krikbuzz.match;

import java.util.List;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import com.krikbuzz.common.KrikbuzzProperties;

/**
 * The single-writer lease for a match's simulator, held in Redis as
 * {@code SET key <instanceId> NX PX ttl}. Renew and release only succeed for the current owner
 * (compare-and-set in Lua). The lease keeps a second simulator idle; the DB fencing update is
 * what makes a stale holder's write impossible.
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
	private final SimProperties props;

	public SimulatorLease(StringRedisTemplate redis, KrikbuzzProperties app, SimProperties props) {
		this.redis = redis;
		this.owner = app.instanceId();
		this.props = props;
	}

	static String key(String matchId) {
		return "krikbuzz:sim:lease:" + matchId;
	}

	public boolean tryAcquire(String matchId) {
		return Boolean.TRUE.equals(redis.opsForValue().setIfAbsent(key(matchId), owner, props.leaseTtl()));
	}

	public boolean renew(String matchId) {
		Long ok = redis.execute(RENEW, List.of(key(matchId)), owner, Long.toString(props.leaseTtl().toMillis()));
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
