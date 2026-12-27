package com.krikbuzz.push;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
class PushRepository {

	record Subscription(long id, long userId, String endpoint, String p256dh, String auth) {
	}

	private final JdbcClient jdbc;

	PushRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/**
	 * Saves (or moves to this user) the endpoint, then keeps only the user's newest
	 * {@code maxPerUser}. Re-subscribing the same browser refreshes its keys.
	 */
	@Transactional
	void save(long userId, String endpoint, String p256dh, String auth, Instant now, int maxPerUser) {
		jdbc.sql("""
				INSERT INTO push_subscriptions (user_id, endpoint, p256dh, auth, created_at)
				VALUES (:user, :endpoint, :p256dh, :auth, :now)
				ON CONFLICT (endpoint) DO UPDATE
				  SET user_id = EXCLUDED.user_id, p256dh = EXCLUDED.p256dh, auth = EXCLUDED.auth,
				      created_at = EXCLUDED.created_at""")
			.param("user", userId)
			.param("endpoint", endpoint)
			.param("p256dh", p256dh)
			.param("auth", auth)
			.param("now", Timestamp.from(now))
			.update();
		jdbc.sql("""
				DELETE FROM push_subscriptions WHERE user_id = :user AND id NOT IN (
				  SELECT id FROM push_subscriptions WHERE user_id = :user ORDER BY created_at DESC, id DESC LIMIT :keep)""")
			.param("user", userId)
			.param("keep", maxPerUser)
			.update();
	}

	boolean delete(long userId, String endpoint) {
		return jdbc.sql("DELETE FROM push_subscriptions WHERE user_id = :user AND endpoint = :endpoint")
			.param("user", userId)
			.param("endpoint", endpoint)
			.update() > 0;
	}

	void deleteGone(long id) {
		jdbc.sql("DELETE FROM push_subscriptions WHERE id = :id").param("id", id).update();
	}

	boolean exists(long userId, String endpoint) {
		return jdbc.sql("SELECT count(*) FROM push_subscriptions WHERE user_id = :user AND endpoint = :endpoint")
			.param("user", userId)
			.param("endpoint", endpoint)
			.query(Long.class)
			.single() > 0;
	}

	int countFor(long userId) {
		return jdbc.sql("SELECT count(*) FROM push_subscriptions WHERE user_id = :user")
			.param("user", userId)
			.query(Integer.class)
			.single();
	}

	List<Subscription> all() {
		return jdbc.sql("SELECT id, user_id, endpoint, p256dh, auth FROM push_subscriptions ORDER BY id")
			.query((rs, i) -> new Subscription(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4),
					rs.getString(5)))
			.list();
	}

}
