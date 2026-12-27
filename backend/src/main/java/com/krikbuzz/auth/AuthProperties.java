package com.krikbuzz.auth;

import java.nio.charset.StandardCharsets;
import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Auth settings, all from the environment (see .env.example). Secrets never live in the repo.
 *
 * @param jwtSecret     HMAC key for HS256 tokens; at least 32 bytes, shared by every instance
 * @param jwtTtl        how long a token is valid
 * @param adminEmail    admin account seeded at startup (blank: no admin is seeded)
 * @param adminPassword its password
 * @param adminName     its display name
 */
@ConfigurationProperties(prefix = "krikbuzz.auth")
public record AuthProperties(String jwtSecret, Duration jwtTtl, String adminEmail, String adminPassword,
		String adminName) {

	static final int MIN_SECRET_BYTES = 32;

	public AuthProperties {
		if (jwtSecret == null || jwtSecret.getBytes(StandardCharsets.UTF_8).length < MIN_SECRET_BYTES) {
			throw new IllegalStateException(
					"JWT_SECRET must be set to at least " + MIN_SECRET_BYTES + " bytes (e.g. `openssl rand -base64 48`)");
		}
		if (jwtTtl == null || jwtTtl.isNegative() || jwtTtl.isZero()) {
			throw new IllegalStateException("JWT_TTL_HOURS must be positive");
		}
	}

}
