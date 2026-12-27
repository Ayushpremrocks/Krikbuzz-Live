package com.krikbuzz.prediction;

import java.time.Clock;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.krikbuzz.match.MatchPublisher;

import tools.jackson.databind.json.JsonMapper;

/**
 * The top 50, cumulative across editions. Reads are cached for a second (fans reload it on every
 * reconnect); the simulator holder re-sends it over the socket whenever an over is scored.
 */
@Service
public class LeaderboardService {

	public static final int TOP = 50;
	private static final long CACHE_MS = 1000;
	private static final Logger log = LoggerFactory.getLogger(LeaderboardService.class);

	private record Cached(List<PredictionRepository.LeaderRow> rows, long at) {
	}

	private final PredictionRepository repo;
	private final MatchPublisher publisher;
	private final JsonMapper json;
	private final Clock clock;
	private volatile Cached cached;

	public LeaderboardService(PredictionRepository repo, MatchPublisher publisher, JsonMapper json, Clock clock) {
		this.repo = repo;
		this.publisher = publisher;
		this.json = json;
		this.clock = clock;
	}

	public List<PredictionRepository.LeaderRow> top(String matchId) {
		Cached c = cached;
		long now = clock.millis();
		if (c != null && now - c.at() < CACHE_MS) {
			return c.rows();
		}
		List<PredictionRepository.LeaderRow> rows = repo.leaderboard(matchId, TOP);
		cached = new Cached(rows, now);
		return rows;
	}

	/** After an over is scored: fresh top 50 to every fan, off the simulator's thread. */
	public void publishAsync(String matchId) {
		Thread.ofVirtual().name("leaderboard").start(() -> {
			try {
				List<PredictionRepository.LeaderRow> rows = repo.leaderboard(matchId, TOP);
				cached = new Cached(rows, clock.millis());
				var msg = json.createObjectNode().put("type", "leaderboard");
				msg.set("top", json.valueToTree(rows));
				publisher.publish(matchId, json.writeValueAsString(msg));
			}
			catch (RuntimeException ex) {
				log.warn("Leaderboard publish failed: {}", ex.toString());
			}
		});
	}

}
