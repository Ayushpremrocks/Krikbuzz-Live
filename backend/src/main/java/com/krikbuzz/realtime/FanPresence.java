package com.krikbuzz.realtime;

import java.time.Clock;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import com.krikbuzz.common.KrikbuzzProperties;

/**
 * Whether any fan is connected to any instance, so commentary calls the LLM only while someone
 * is watching. Each instance with sockets stamps itself into a Redis sorted set every 2 s; the
 * simulator holder reads it (fans may all be on the other instance).
 */
@Component
public class FanPresence implements SmartLifecycle {

	static final String KEY = "krikbuzz:watchers";
	static final long BEAT_MS = 2_000;
	static final long FRESH_MS = 6_000;

	private static final Logger log = LoggerFactory.getLogger(FanPresence.class);

	private final MatchHub hub;
	private final StringRedisTemplate redis;
	private final Clock clock;
	private final String instance;
	private volatile Thread beat;

	public FanPresence(MatchHub hub, StringRedisTemplate redis, Clock clock, KrikbuzzProperties props) {
		this.hub = hub;
		this.redis = redis;
		this.clock = clock;
		this.instance = props.instanceId();
	}

	public boolean anyWatching() {
		if (hub.connectedCount() > 0) {
			return true;
		}
		try {
			Long n = redis.opsForZSet().count(KEY, clock.millis() - FRESH_MS, Double.POSITIVE_INFINITY);
			return n != null && n > 0;
		}
		catch (RuntimeException ex) {
			return false;
		}
	}

	void stamp() {
		long now = clock.millis();
		if (hub.connectedCount() > 0) {
			redis.opsForZSet().add(KEY, instance, now);
		}
		else {
			redis.opsForZSet().remove(KEY, instance);
		}
		redis.opsForZSet().removeRangeByScore(KEY, Double.NEGATIVE_INFINITY, now - FRESH_MS);
	}

	@Override
	public synchronized void start() {
		if (beat != null) {
			return;
		}
		beat = Thread.ofVirtual().name("fan-presence").start(() -> {
			while (!Thread.currentThread().isInterrupted()) {
				try {
					stamp();
				}
				catch (RuntimeException ex) {
					log.debug("Presence stamp failed: {}", ex.toString());
				}
				try {
					Thread.sleep(BEAT_MS);
				}
				catch (InterruptedException ex) {
					return;
				}
			}
		});
	}

	@Override
	public synchronized void stop() {
		Thread t = beat;
		beat = null;
		if (t != null) {
			t.interrupt();
		}
	}

	@Override
	public boolean isRunning() {
		return beat != null;
	}

}
