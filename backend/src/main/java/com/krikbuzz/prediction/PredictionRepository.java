package com.krikbuzz.prediction;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import com.krikbuzz.match.MatchRepository;

/** SQL for predictions. Scoring and voiding only ever move rows out of {@code pending}. */
@Repository
public class PredictionRepository {

	public record Prediction(long id, long userId, int edition, int innings, int over, String bucket, String status,
			int points, Integer actualRuns, Instant createdAt) {
	}

	public record LeaderRow(int rank, long userId, String name, int points, int predictions) {
	}

	/** The lock row read: blocks while a ball transaction holds {@code matches}, then sees its commit. */
	public record EditionState(int currentEdition, boolean finished, int closedInnings) {
	}

	private final JdbcClient jdbc;

	public PredictionRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	private static Timestamp utc(Instant at) {
		return Timestamp.from(at);
	}

	public Optional<EditionState> lockForPrediction(String matchId) {
		// The fair queue in front of the row lock (shared; the ball takes it exclusive).
		jdbc.sql("SELECT pg_advisory_xact_lock_shared(:space, hashtext(:id))")
			.param("space", MatchRepository.LOCK_SPACE)
			.param("id", matchId)
			.query((rs, n) -> 1)
			.single();
		return jdbc.sql("SELECT current_edition FROM matches WHERE id = :id FOR SHARE")
			.param("id", matchId)
			.query(Integer.class)
			.optional()
			.map(edition -> jdbc.sql("""
					SELECT finished_at IS NOT NULL AS finished, closed_innings
					FROM editions WHERE match_id = :id AND edition = :edition""")
				.param("id", matchId)
				.param("edition", edition)
				.query((rs, n) -> new EditionState(edition, rs.getBoolean("finished"), rs.getInt("closed_innings")))
				.optional()
				// Edition 0 (nothing bowled yet) has no row: treat it as finished, so predictions bind to 1.
				.orElse(new EditionState(edition, true, 0)));
	}

	public boolean overStarted(String matchId, int edition, int innings, int over) {
		return jdbc.sql("""
				SELECT EXISTS (SELECT 1 FROM overs
				  WHERE match_id = :id AND edition = :edition AND innings = :innings AND over_no = :over)""")
			.param("id", matchId)
			.param("edition", edition)
			.param("innings", innings)
			.param("over", over)
			.query(Boolean.class)
			.single();
	}

	/** Throws DuplicateKeyException if this user already predicted the over. */
	public Prediction insert(long userId, String matchId, int edition, int innings, int over, Bucket bucket,
			Instant now) {
		long id = jdbc.sql("""
				INSERT INTO predictions (user_id, match_id, edition, innings, over_no, bucket, created_at)
				VALUES (:user, :id, :edition, :innings, :over, :bucket, :at)
				RETURNING id""")
			.param("user", userId)
			.param("id", matchId)
			.param("edition", edition)
			.param("innings", innings)
			.param("over", over)
			.param("bucket", bucket.wire())
			.param("at", utc(now))
			.query(Long.class)
			.single();
		return new Prediction(id, userId, edition, innings, over, bucket.wire(), "pending", 0, null, now);
	}

	/**
	 * Scores every pending prediction for one over. Idempotent: scored rows are never touched again.
	 *
	 * @return how many predictions were scored
	 */
	public int scoreOver(String matchId, int edition, int innings, int over, int runs, Instant now) {
		Bucket actual = Bucket.of(runs);
		return jdbc.sql("""
				UPDATE predictions SET status = 'scored', actual_runs = :runs, scored_at = :at,
				  points = CASE abs((CASE bucket WHEN '0-5' THEN 0 WHEN '6-10' THEN 1 ELSE 2 END) - :actual)
				             WHEN 0 THEN :exact WHEN 1 THEN :adjacent ELSE 0 END
				WHERE match_id = :id AND edition = :edition AND innings = :innings AND over_no = :over
				  AND status = 'pending'""")
			.param("id", matchId)
			.param("edition", edition)
			.param("innings", innings)
			.param("over", over)
			.param("runs", runs)
			.param("actual", actual.ordinal())
			.param("exact", Bucket.EXACT_POINTS)
			.param("adjacent", Bucket.ADJACENT_POINTS)
			.param("at", utc(now))
			.update();
	}

	/**
	 * Voids what is still pending for an innings that has ended (or the whole edition, with
	 * {@code innings} null). Run after the last over is scored, so only overs that never started
	 * are left.
	 */
	public int voidPending(String matchId, int edition, Integer innings, Instant now) {
		return jdbc.sql("""
				UPDATE predictions SET status = 'void', points = 0, scored_at = :at
				WHERE match_id = :id AND edition = :edition AND (CAST(:innings AS smallint) IS NULL OR innings = :innings)
				  AND status = 'pending'""")
			.param("id", matchId)
			.param("edition", edition)
			.param("innings", innings)
			.param("at", utc(now))
			.update();
	}

	public void closeInnings(String matchId, int edition, int innings) {
		jdbc.sql("""
				UPDATE editions SET closed_innings = GREATEST(closed_innings, :innings)
				WHERE match_id = :id AND edition = :edition""")
			.param("id", matchId)
			.param("edition", edition)
			.param("innings", innings)
			.update();
	}

	public Optional<Prediction> find(long userId, String matchId, int edition, int innings, int over) {
		return jdbc.sql("""
				SELECT * FROM predictions
				WHERE user_id = :user AND match_id = :id AND edition = :edition AND innings = :innings AND over_no = :over""")
			.param("user", userId)
			.param("id", matchId)
			.param("edition", edition)
			.param("innings", innings)
			.param("over", over)
			.query(PredictionRepository::map)
			.optional();
	}

	public List<Prediction> recent(long userId, String matchId, int limit) {
		return jdbc.sql("""
				SELECT * FROM predictions WHERE user_id = :user AND match_id = :id
				ORDER BY created_at DESC, id DESC LIMIT :limit""")
			.param("user", userId)
			.param("id", matchId)
			.param("limit", limit)
			.query(PredictionRepository::map)
			.list();
	}

	/** Cumulative over all editions; competition ranking (1, 1, 3); ties ordered by name. */
	public List<LeaderRow> leaderboard(String matchId, int limit) {
		return jdbc.sql("""
				SELECT rank() OVER (ORDER BY t.points DESC) AS rank, t.user_id, u.name, t.points, t.predictions
				FROM (SELECT user_id, sum(points) AS points, count(*) AS predictions
				      FROM predictions WHERE match_id = :id GROUP BY user_id) t
				JOIN users u ON u.id = t.user_id
				ORDER BY t.points DESC, u.name, t.user_id
				LIMIT :limit""")
			.param("id", matchId)
			.param("limit", limit)
			.query((rs, n) -> new LeaderRow(rs.getInt("rank"), rs.getLong("user_id"), rs.getString("name"),
					rs.getInt("points"), rs.getInt("predictions")))
			.list();
	}

	private static Prediction map(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
		int actual = rs.getInt("actual_runs");
		return new Prediction(rs.getLong("id"), rs.getLong("user_id"), rs.getInt("edition"), rs.getInt("innings"),
				rs.getInt("over_no"), rs.getString("bucket"), rs.getString("status"), rs.getInt("points"),
				rs.wasNull() ? null : actual, rs.getTimestamp("created_at").toInstant());
	}

}
