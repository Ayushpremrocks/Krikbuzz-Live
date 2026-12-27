package com.krikbuzz.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtException;

class JwtTokensTest {

	private static final String SECRET = "unit-test-secret-0123456789abcdef-0123456789";
	private static final Instant T0 = Instant.parse("2026-12-27T10:00:00Z");
	private static final User FAN = new User(42, "fan@example.com", "hash", "Fan", "fan");

	private static AuthProperties props(String secret) {
		return new AuthProperties(secret, Duration.ofHours(12), "", "", "Admin");
	}

	private static JwtTokens at(Instant now) {
		return new JwtTokens(props(SECRET), Clock.fixed(now, ZoneOffset.UTC));
	}

	@Test
	void issuedTokenCarriesSubjectRoleNameAndTwelveHourExpiry() {
		Jwt jwt = at(T0).decoder().decode(at(T0).issue(FAN));

		assertThat(jwt.getSubject()).isEqualTo("42");
		assertThat(jwt.getClaimAsString("role")).isEqualTo("fan");
		assertThat(jwt.getClaimAsString("name")).isEqualTo("Fan");
		assertThat(jwt.getIssuedAt()).isEqualTo(T0);
		assertThat(jwt.getExpiresAt()).isEqualTo(T0.plus(Duration.ofHours(12)));
		assertThat(jwt.getHeaders()).containsEntry("alg", "HS256");
	}

	@Test
	void tokenIsAcceptedJustBeforeExpiryAndRejectedAfterIt() {
		String token = at(T0).issue(FAN);

		assertThat(at(T0.plus(Duration.ofHours(12)).minusSeconds(1)).decoder().decode(token).getSubject()).isEqualTo("42");
		// Spring allows 60 s of clock skew by default.
		assertThatThrownBy(() -> at(T0.plus(Duration.ofHours(12)).plusSeconds(61)).decoder().decode(token))
			.isInstanceOf(JwtException.class);
	}

	@Test
	void tokenSignedWithAnotherSecretIsRejected() {
		String foreign = new JwtTokens(props("another-secret-that-is-long-enough-000000"), Clock.fixed(T0, ZoneOffset.UTC)).issue(FAN);

		assertThatThrownBy(() -> at(T0).decoder().decode(foreign)).isInstanceOf(JwtException.class);
	}

	@Test
	void tokensAreSharedAcrossInstancesWithTheSameSecret() {
		String fromApp1 = at(T0).issue(FAN);

		assertThat(at(T0).decoder().decode(fromApp1).getSubject()).isEqualTo("42");
	}

	@Test
	void missingOrShortSecretFailsFastAtStartup() {
		assertThatThrownBy(() -> props("")).isInstanceOf(IllegalStateException.class).hasMessageContaining("JWT_SECRET");
		assertThatThrownBy(() -> props(null)).isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> props("x".repeat(31))).isInstanceOf(IllegalStateException.class);
	}

}
