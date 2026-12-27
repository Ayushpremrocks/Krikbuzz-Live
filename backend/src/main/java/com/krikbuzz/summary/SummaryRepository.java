package com.krikbuzz.summary;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import tools.jackson.databind.json.JsonMapper;

@Repository
public class SummaryRepository {

	public record Stored(int edition, int innings, long ballSeq, String summary, List<String> highlights,
			String source, Instant createdAt) {
	}

	private final JdbcClient jdbc;
	private final JsonMapper json;

	public SummaryRepository(JdbcClient jdbc, JsonMapper json) {
		this.jdbc = jdbc;
		this.json = json;
	}

	/** Exactly once per innings: a second writer (or a retry) changes nothing. */
	public boolean insert(String matchId, Stored s) {
		return jdbc.sql("""
				INSERT INTO innings_summaries (match_id, edition, innings, ball_seq, summary, highlights, source, created_at)
				VALUES (:id, :edition, :innings, :seq, :summary, CAST(:highlights AS jsonb), :source, :at)
				ON CONFLICT DO NOTHING""")
			.param("id", matchId).param("edition", s.edition()).param("innings", s.innings())
			.param("seq", s.ballSeq()).param("summary", s.summary())
			.param("highlights", json.writeValueAsString(s.highlights())).param("source", s.source())
			.param("at", Timestamp.from(s.createdAt()))
			.update() == 1;
	}

	public List<Stored> forEdition(String matchId, int edition) {
		return jdbc.sql("""
				SELECT edition, innings, ball_seq, summary, highlights::text AS highlights, source, created_at
				FROM innings_summaries WHERE match_id = :id AND edition = :edition ORDER BY innings""")
			.param("id", matchId).param("edition", edition)
			.query((rs, i) -> new Stored(rs.getInt("edition"), rs.getInt("innings"), rs.getLong("ball_seq"),
					rs.getString("summary"), List.of(json.readValue(rs.getString("highlights"), String[].class)),
					rs.getString("source"), rs.getTimestamp("created_at").toInstant()))
			.list();
	}

}
