package com.krikbuzz.auth;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class UserRepository {

	private static final String COLUMNS = "id, email, password_hash, name, role";

	private final JdbcClient jdbc;
	private final Clock clock;

	public UserRepository(JdbcClient jdbc, Clock clock) {
		this.jdbc = jdbc;
		this.clock = clock;
	}

	/** Inserts a new account. Throws DuplicateKeyException if the email is taken. */
	public User insert(String email, String passwordHash, String name, String role) {
		return jdbc.sql("""
				INSERT INTO users (email, password_hash, name, role, created_at)
				VALUES (:email, :hash, :name, :role, :now)
				RETURNING %s""".formatted(COLUMNS))
			.param("email", email)
			.param("hash", passwordHash)
			.param("name", name)
			.param("role", role)
			.param("now", OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC))
			.query(User.class)
			.single();
	}

	public Optional<User> findByEmail(String email) {
		return jdbc.sql("SELECT " + COLUMNS + " FROM users WHERE email = :email")
			.param("email", email)
			.query(User.class)
			.optional();
	}

	public Optional<User> findById(long id) {
		return jdbc.sql("SELECT " + COLUMNS + " FROM users WHERE id = :id")
			.param("id", id)
			.query(User.class)
			.optional();
	}

	/**
	 * Creates the admin, or makes an existing account with that email an admin with the given
	 * password and name. Safe when several instances start at once.
	 */
	public void upsertAdmin(String email, String passwordHash, String name) {
		jdbc.sql("""
				INSERT INTO users (email, password_hash, name, role, created_at)
				VALUES (:email, :hash, :name, 'admin', :now)
				ON CONFLICT (email) DO UPDATE
				SET password_hash = EXCLUDED.password_hash, name = EXCLUDED.name, role = 'admin'""")
			.param("email", email)
			.param("hash", passwordHash)
			.param("name", name)
			.param("now", OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC))
			.update();
	}

}
