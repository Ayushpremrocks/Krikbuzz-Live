package com.krikbuzz.match;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Publishes committed match messages to Redis. Every instance subscribes and fans out to its
 * own sockets. Publishing happens only after the DB commit, so a published ball is always
 * readable by replay and gap repair.
 */
@Component
public class MatchPublisher {

	private final StringRedisTemplate redis;

	public MatchPublisher(StringRedisTemplate redis) {
		this.redis = redis;
	}

	public static String channel(String matchId) {
		return "krikbuzz:match:" + matchId;
	}

	public void publish(String matchId, String message) {
		redis.convertAndSend(channel(matchId), message);
	}

}
