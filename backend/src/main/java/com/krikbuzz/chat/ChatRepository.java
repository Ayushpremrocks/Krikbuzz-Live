package com.krikbuzz.chat;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class ChatRepository {

	public record Message(long id, long userId, String userName, String text, Instant createdAt) {
	}

	private final JdbcClient jdbc;

	public ChatRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** Saves under the match's current edition (chat is pruned with old editions). */
	public long insert(String matchId, long userId, String text, Instant at) {
		return jdbc.sql("""
				INSERT INTO chat_messages (match_id, edition, user_id, text, created_at)
				SELECT id, current_edition, :user, :text, :at FROM matches WHERE id = :id
				RETURNING id""")
			.param("id", matchId)
			.param("user", userId)
			.param("text", text)
			.param("at", Timestamp.from(at))
			.query(Long.class)
			.single();
	}

	/** The latest {@code limit} messages, oldest first. */
	public List<Message> recent(String matchId, int limit) {
		return jdbc.sql("""
				SELECT * FROM (
				  SELECT c.id, c.user_id, u.name, c.text, c.created_at
				  FROM chat_messages c JOIN users u ON u.id = c.user_id
				  WHERE c.match_id = :id ORDER BY c.id DESC LIMIT :limit) latest
				ORDER BY id""")
			.param("id", matchId)
			.param("limit", limit)
			.query((rs, n) -> new Message(rs.getLong("id"), rs.getLong("user_id"), rs.getString("name"),
					rs.getString("text"), rs.getTimestamp("created_at").toInstant()))
			.list();
	}

}
