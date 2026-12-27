package com.krikbuzz.match;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import tools.jackson.databind.json.JsonMapper;

/** All SQL for matches, editions, balls and overs. Parameterised queries only. */
@Repository
public class MatchRepository {

	private final JdbcClient jdbc;
	private final JsonMapper json;

	public MatchRepository(JdbcClient jdbc, JsonMapper json) {
		this.jdbc = jdbc;
		this.json = json;
	}

	/** {@code finished}: the current edition has a result (including an admin abandon). */
	/** Advisory lock namespace for match write ordering. */
	public static final int LOCK_SPACE = 4242;

	public record MatchRow(String id, String title, int currentEdition, long lastSeq, boolean finished) {
	}

	public record StoredBall(long seq, String payload, String commentary, String commentarySource) {
	}

	public Optional<MatchRow> match(String matchId) {
		return jdbc.sql("""
				SELECT m.id, m.title, m.current_edition, m.last_seq, coalesce(e.finished_at IS NOT NULL, false) AS finished
				FROM matches m LEFT JOIN editions e ON e.match_id = m.id AND e.edition = m.current_edition
				WHERE m.id = :id""")
			.param("id", matchId)
			.query(MatchRow.class)
			.optional();
	}

	public long lastSeq(String matchId) {
		return jdbc.sql("SELECT last_seq FROM matches WHERE id = :id").param("id", matchId).query(Long.class).single();
	}

	/**
	 * The fencing step of every ball tx: bumps last_seq only if nobody else has written since we
	 * last read it. Returns false for a stale writer, which must abort.
	 */
	public boolean advanceSeq(String matchId, long expected, int edition) {
		return jdbc.sql("""
				UPDATE matches SET last_seq = last_seq + 1, current_edition = :edition
				WHERE id = :id AND last_seq = :expected""")
			.param("id", matchId)
			.param("expected", expected)
			.param("edition", edition)
			.update() == 1;
	}

	public void insertEdition(String matchId, EditionSetup setup, Instant startedAt) {
		jdbc.sql("""
				INSERT INTO editions (match_id, edition, home, away, batting_first, started_at)
				VALUES (:id, :edition, CAST(:home AS jsonb), CAST(:away AS jsonb), :first, :at)""")
			.param("id", matchId)
			.param("edition", setup.edition())
			.param("home", json.writeValueAsString(setup.home()))
			.param("away", json.writeValueAsString(setup.away()))
			.param("first", setup.homeBatsFirst() ? "home" : "away")
			.param("at", utc(startedAt))
			.update();
	}

	/**
	 * The fair queue in front of the {@code matches} row lock. Row locks let new FOR SHARE readers
	 * keep slipping in ahead of a waiting writer, so a steady stream of predictions could hold a
	 * ball back indefinitely (measured: 135 ms behind a 200 ms burst). Advisory locks go through
	 * the lock manager, which queues a new shared request behind a waiting exclusive one: the
	 * ball only waits for predictions already in flight. Held until the transaction ends.
	 */
	public void enterWriteQueue(String matchId) {
		jdbc.sql("SELECT pg_advisory_xact_lock(:space, hashtext(:id))").param("space", LOCK_SPACE).param("id", matchId)
			.query((rs, n) -> 1).single();
	}

	/** Takes the match's row lock (as a ball transaction's fencing update does). */
	public void lockMatch(String matchId) {
		jdbc.sql("SELECT id FROM matches WHERE id = :id FOR UPDATE").param("id", matchId).query(String.class).single();
	}

	public void finishEdition(String matchId, int edition, String result, Instant finishedAt) {
		jdbc.sql("UPDATE editions SET result = :result, finished_at = :at WHERE match_id = :id AND edition = :edition")
			.param("id", matchId)
			.param("edition", edition)
			.param("result", result)
			.param("at", utc(finishedAt))
			.update();
	}

	public Optional<EditionSetup> edition(String matchId, int edition) {
		return jdbc.sql("SELECT edition, home::text, away::text, batting_first FROM editions WHERE match_id = :id AND edition = :edition")
			.param("id", matchId)
			.param("edition", edition)
			.query((rs, n) -> new EditionSetup(rs.getInt(1), json.readValue(rs.getString(2), Team.class),
					json.readValue(rs.getString(3), Team.class), "home".equals(rs.getString(4))))
			.optional();
	}

	public Optional<String> editionResult(String matchId, int edition) {
		return jdbc.sql("SELECT result FROM editions WHERE match_id = :id AND edition = :edition")
			.param("id", matchId)
			.param("edition", edition)
			.query(String.class)
			.optional();
	}

	/** Keeps only the latest {@code retain} editions of ball data. */
	public void pruneEditionsBefore(String matchId, int keepFrom) {
		jdbc.sql("DELETE FROM balls WHERE match_id = :id AND edition < :keep").param("id", matchId).param("keep", keepFrom).update();
		jdbc.sql("DELETE FROM overs WHERE match_id = :id AND edition < :keep").param("id", matchId).param("keep", keepFrom).update();
		jdbc.sql("DELETE FROM chat_messages WHERE match_id = :id AND edition < :keep").param("id", matchId)
			.param("keep", keepFrom).update();
		jdbc.sql("DELETE FROM innings_summaries WHERE match_id = :id AND edition < :keep").param("id", matchId)
			.param("keep", keepFrom).update();
	}

	public void insertBall(String matchId, Ball b, String payload) {
		jdbc.sql("""
				INSERT INTO balls (match_id, seq, edition, innings, over_no, ball_in_over, is_legal, batter, non_striker,
				  bowler, runs_bat, extra_type, extra_runs, wicket_kind, player_out, fielder, free_hit, created_at, payload)
				VALUES (:id, :seq, :edition, :innings, :over, :bio, :legal, :batter, :ns, :bowler, :runs, :xt, :xr,
				  :wk, :out, :fielder, :fh, :at, :payload)""")
			.param("id", matchId)
			.param("seq", b.seq())
			.param("edition", b.edition())
			.param("innings", b.innings())
			.param("over", b.over())
			.param("bio", b.ballInOver())
			.param("legal", b.isLegal())
			.param("batter", b.batter())
			.param("ns", b.nonStriker())
			.param("bowler", b.bowler())
			.param("runs", b.runsBat())
			.param("xt", b.extraType())
			.param("xr", b.extraRuns())
			.param("wk", b.wicketKind())
			.param("out", b.playerOut())
			.param("fielder", b.fielder())
			.param("fh", b.freeHit())
			.param("at", utc(Instant.ofEpochMilli(b.createdAt())))
			.param("payload", payload)
			.update();
	}

	/** Same tx as the over's first delivery: this row is the prediction lock. */
	public void startOver(String matchId, int edition, int innings, int over, long firstSeq) {
		jdbc.sql("""
				INSERT INTO overs (match_id, edition, innings, over_no, first_seq, status)
				VALUES (:id, :edition, :innings, :over, :seq, 'started')""")
			.param("id", matchId)
			.param("edition", edition)
			.param("innings", innings)
			.param("over", over)
			.param("seq", firstSeq)
			.update();
	}

	public void completeOver(String matchId, int edition, int innings, int over, int runs) {
		jdbc.sql("""
				UPDATE overs SET runs = :runs, status = 'complete'
				WHERE match_id = :id AND edition = :edition AND innings = :innings AND over_no = :over""")
			.param("id", matchId)
			.param("edition", edition)
			.param("innings", innings)
			.param("over", over)
			.param("runs", runs)
			.update();
	}

	/** Exactly one commentary line per ball: only fills it if still empty. */
	public boolean setCommentary(String matchId, long seq, String text, String source) {
		return jdbc.sql("""
				UPDATE balls SET commentary = :text, commentary_source = :source
				WHERE match_id = :id AND seq = :seq AND commentary IS NULL""")
			.param("id", matchId)
			.param("seq", seq)
			.param("text", text)
			.param("source", source)
			.update() == 1;
	}

	public List<Ball> editionBalls(String matchId, int edition) {
		return jdbc.sql("""
				SELECT seq, edition, innings, over_no, ball_in_over, is_legal, batter, non_striker, bowler, runs_bat,
				  extra_type, extra_runs, wicket_kind, player_out, fielder, free_hit, created_at
				FROM balls WHERE match_id = :id AND edition = :edition ORDER BY seq""")
			.param("id", matchId)
			.param("edition", edition)
			.query(MatchRepository::ball)
			.list();
	}

	/** Every retained ball after {@code since}, in seq order. */
	public List<StoredBall> ballsAfter(String matchId, long since) {
		return jdbc.sql("SELECT seq, payload, commentary, commentary_source FROM balls WHERE match_id = :id AND seq > :since ORDER BY seq")
			.param("id", matchId)
			.param("since", since)
			.query(StoredBall.class)
			.list();
	}

	/** Balls in (from, to], for filling a gap in the live stream. */
	public List<StoredBall> ballsBetween(String matchId, long fromExclusive, long toInclusive) {
		return jdbc.sql("""
				SELECT seq, payload, commentary, commentary_source FROM balls
				WHERE match_id = :id AND seq > :from AND seq <= :to ORDER BY seq""")
			.param("id", matchId)
			.param("from", fromExclusive)
			.param("to", toInclusive)
			.query(StoredBall.class)
			.list();
	}

	private static Ball ball(ResultSet rs, int row) throws SQLException {
		int xr = rs.getInt("extra_runs");
		Timestamp at = rs.getTimestamp("created_at");
		return new Ball(rs.getLong("seq"), rs.getInt("edition"), rs.getInt("innings"), rs.getInt("over_no"),
				rs.getInt("ball_in_over"), rs.getBoolean("is_legal"), rs.getString("batter"), rs.getString("non_striker"),
				rs.getString("bowler"), rs.getInt("runs_bat"), rs.getString("extra_type"), xr, rs.getString("wicket_kind"),
				rs.getString("player_out"), rs.getString("fielder"), rs.getBoolean("free_hit"), at.getTime());
	}

	private static OffsetDateTime utc(Instant instant) {
		return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
	}

}
