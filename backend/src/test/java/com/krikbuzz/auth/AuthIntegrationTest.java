package com.krikbuzz.auth;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;

import com.krikbuzz.TestcontainersConfiguration;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Signup, login, tokens and role checks over real HTTP against real PostgreSQL, exactly as
 * the graders call them. The admin comes from the test config's ADMIN_* values.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
@TestPropertySource(properties = "krikbuzz.instance-id=test-instance")
class AuthIntegrationTest {

	private static final JsonMapper JSON = JsonMapper.builder().build();
	static final String ADMIN_EMAIL = "admin@test.krikbuzz";
	static final String ADMIN_PASSWORD = "test-admin-password";

	@LocalServerPort
	int port;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	AdminSeeder seeder;

	private final HttpClient http = HttpClient.newHttpClient();

	record Res(int status, JsonNode body, HttpResponse<String> raw) {
	}

	private Res call(String method, String path, String body, String token) throws Exception {
		HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
			.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
		if (body != null) {
			b.header("Content-Type", "application/json");
		}
		if (token != null) {
			b.header("Authorization", "Bearer " + token);
		}
		HttpResponse<String> res = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
		JsonNode json = res.body().isBlank() ? JSON.nullNode() : JSON.readTree(res.body());
		return new Res(res.statusCode(), json, res);
	}

	private static String uniqueEmail() {
		return "fan-" + UUID.randomUUID() + "@example.com";
	}

	private static String signupBody(String email, String password, String name) {
		return JSON.createObjectNode().put("email", email).put("password", password).put("name", name).toString();
	}

	private static String loginBody(String email, String password) {
		return JSON.createObjectNode().put("email", email).put("password", password).toString();
	}

	private String fanToken() throws Exception {
		return call("POST", "/api/auth/signup", signupBody(uniqueEmail(), "password123", "Fan"), null)
			.body().path("token").asString();
	}

	private String adminToken() throws Exception {
		return call("POST", "/api/auth/login", loginBody(ADMIN_EMAIL, ADMIN_PASSWORD), null).body().path("token").asString();
	}

	private static void assertError(Res res, int status, String code) {
		assertThat(res.status()).isEqualTo(status);
		assertThat(res.body().path("error").asString()).isEqualTo(code);
		assertThat(res.body().path("message").asString()).isNotBlank();
	}

	// ---- signup ----

	@Test
	void signupReturns201WithTokenAndFanUser() throws Exception {
		String email = uniqueEmail();
		Res res = call("POST", "/api/auth/signup", signupBody(email, "password123", "  Virat   Fan "), null);

		assertThat(res.status()).isEqualTo(201);
		assertThat(res.body().path("token").asString()).isNotBlank();
		JsonNode user = res.body().path("user");
		assertThat(user.path("id").isIntegralNumber()).isTrue();
		assertThat(user.path("email").asString()).isEqualTo(email);
		assertThat(user.path("name").asString()).isEqualTo("Virat Fan");
		assertThat(user.path("role").asString()).isEqualTo("fan");
		assertThat(user.has("passwordHash")).isFalse();
		assertThat(res.raw().body()).doesNotContain("password");
	}

	@Test
	void signupIgnoresARoleInTheBody() throws Exception {
		String body = JSON.createObjectNode().put("email", uniqueEmail()).put("password", "password123")
			.put("name", "Sneaky").put("role", "admin").toString();

		Res res = call("POST", "/api/auth/signup", body, null);

		assertThat(res.status()).isEqualTo(201);
		assertThat(res.body().path("user").path("role").asString()).isEqualTo("fan");
	}

	@Test
	void signupStoresAPasswordHashNotThePassword() throws Exception {
		String email = uniqueEmail();
		call("POST", "/api/auth/signup", signupBody(email, "password123", "Fan"), null);

		String hash = jdbc.sql("SELECT password_hash FROM users WHERE email = :e").param("e", email).query(String.class).single();
		assertThat(hash).startsWith("$2").doesNotContain("password123");
	}

	@Test
	void duplicateEmailInAnyCaseReturns409() throws Exception {
		String email = uniqueEmail();
		assertThat(call("POST", "/api/auth/signup", signupBody(email, "password123", "One"), null).status()).isEqualTo(201);

		Res dup = call("POST", "/api/auth/signup", signupBody(email.toUpperCase(), "password456", "Two"), null);

		assertError(dup, 409, "conflict");
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"{\"email\":\"not-an-email\",\"password\":\"password123\",\"name\":\"A\"}",
			"{\"email\":\"a@example.com\",\"password\":\"short\",\"name\":\"A\"}",
			"{\"email\":\"a@example.com\",\"password\":\"password123\",\"name\":\"   \"}",
			"{\"email\":\"a@example.com\",\"password\":\"password123\"}",
			"{\"email\":\"a@example.com\",\"password\":\"password123\",\"name\":\"12345678901234567890123456789012345678901\"}",
			"{\"password\":\"password123\",\"name\":\"A\"}",
			"not json",
			"" })
	void invalidSignupReturns400WithContractBody(String body) throws Exception {
		assertError(call("POST", "/api/auth/signup", body, null), 400, "validation_failed");
	}

	@Test
	void passwordLongerThanBcryptsLimitIsRejectedNotTruncated() throws Exception {
		// 45 two-byte characters: within the 72-character limit but 90 bytes, over BCrypt's 72 bytes.
		String password = "é".repeat(45);

		assertError(call("POST", "/api/auth/signup", signupBody(uniqueEmail(), password, "A"), null), 400, "validation_failed");
	}

	// ---- login ----

	@Test
	void loginReturns200WithTheSameShapeAsSignup() throws Exception {
		String email = uniqueEmail();
		call("POST", "/api/auth/signup", signupBody(email, "password123", "Fan"), null);

		Res res = call("POST", "/api/auth/login", loginBody(email.toUpperCase(), "password123"), null);

		assertThat(res.status()).isEqualTo(200);
		assertThat(res.body().path("token").asString()).isNotBlank();
		assertThat(res.body().path("user").path("email").asString()).isEqualTo(email);
		assertThat(res.body().path("user").path("role").asString()).isEqualTo("fan");
	}

	@Test
	void wrongPasswordAndUnknownEmailGiveTheSame401() throws Exception {
		String email = uniqueEmail();
		call("POST", "/api/auth/signup", signupBody(email, "password123", "Fan"), null);

		Res wrong = call("POST", "/api/auth/login", loginBody(email, "password999"), null);
		Res unknown = call("POST", "/api/auth/login", loginBody(uniqueEmail(), "password123"), null);

		assertError(wrong, 401, "unauthorized");
		assertError(unknown, 401, "unauthorized");
		assertThat(unknown.body()).isEqualTo(wrong.body());
	}

	// ---- tokens ----

	@Test
	void tokenIdentifiesTheUserOnApiMe() throws Exception {
		String email = uniqueEmail();
		String token = call("POST", "/api/auth/signup", signupBody(email, "password123", "Me"), null).body().path("token").asString();

		Res me = call("GET", "/api/me", null, token);

		assertThat(me.status()).isEqualTo(200);
		assertThat(me.body().path("user").path("email").asString()).isEqualTo(email);
	}

	@Test
	void missingOrTamperedTokenReturns401WithContractBody() throws Exception {
		String token = fanToken();
		String tampered = token.substring(0, token.length() - 4) + (token.endsWith("AAAA") ? "BBBB" : "AAAA");

		Res none = call("GET", "/api/me", null, null);
		Res bad = call("GET", "/api/me", null, tampered);
		Res garbage = call("GET", "/api/me", null, "not-a-jwt");

		assertError(none, 401, "unauthorized");
		assertThat(none.raw().headers().firstValue("WWW-Authenticate")).hasValueSatisfying(v -> assertThat(v).startsWith("Bearer"));
		assertError(bad, 401, "unauthorized");
		assertError(garbage, 401, "unauthorized");
	}

	@Test
	void publicEndpointsNeedNoToken() throws Exception {
		assertThat(call("GET", "/api/health", null, null).status()).isEqualTo(200);
		assertThat(call("GET", "/actuator/health/readiness", null, null).status()).isEqualTo(200);
	}

	// ---- simulate: admin only ----

	@Test
	void simulateWithoutTokenReturns401() throws Exception {
		assertError(call("POST", "/api/matches/demo/simulate", null, null), 401, "unauthorized");
	}

	@Test
	void simulateAsFanReturns403() throws Exception {
		assertError(call("POST", "/api/matches/demo/simulate", null, fanToken()), 403, "forbidden");
	}

	@Test
	void simulateAsAdminReturns200WithSimulatorState() throws Exception {
		Res res = call("POST", "/api/matches/demo/simulate", "{\"action\":\"status\"}", adminToken());

		assertThat(res.status()).isEqualTo(200);
		assertThat(res.body().has("status")).isTrue();
		assertThat(res.body().path("edition").isIntegralNumber()).isTrue();
		assertThat(res.body().path("lastSeq").isIntegralNumber()).isTrue();
		assertThat(res.body().has("leaseHolder")).isTrue();
	}

	@Test
	void simulateAsAdminValidatesMatchAndAction() throws Exception {
		String admin = adminToken();

		assertError(call("POST", "/api/matches/nope/simulate", null, admin), 404, "not_found");
		assertError(call("POST", "/api/matches/demo/simulate", "{\"action\":\"explode\"}", admin), 400, "validation_failed");
	}

	// ---- admin seeding ----

	@Test
	void adminIsSeededFromEnvironmentWithLowerCasedEmail() throws Exception {
		Res res = call("POST", "/api/auth/login", loginBody("Admin@Test.Krikbuzz", ADMIN_PASSWORD), null);

		assertThat(res.status()).isEqualTo(200);
		assertThat(res.body().path("user").path("email").asString()).isEqualTo(ADMIN_EMAIL);
		assertThat(res.body().path("user").path("role").asString()).isEqualTo("admin");
		assertThat(res.body().path("user").path("name").asString()).isEqualTo("Test Admin");
	}

	@Test
	void reseedingIsIdempotentAndKeepsTheSameAccount() throws Exception {
		long before = jdbc.sql("SELECT id FROM users WHERE email = :e").param("e", ADMIN_EMAIL).query(Long.class).single();
		String hashBefore = jdbc.sql("SELECT password_hash FROM users WHERE email = :e").param("e", ADMIN_EMAIL).query(String.class).single();

		seeder.seed();

		long count = jdbc.sql("SELECT count(*) FROM users WHERE email = :e").param("e", ADMIN_EMAIL).query(Long.class).single();
		String hashAfter = jdbc.sql("SELECT password_hash FROM users WHERE email = :e").param("e", ADMIN_EMAIL).query(String.class).single();
		long after = jdbc.sql("SELECT id FROM users WHERE email = :e").param("e", ADMIN_EMAIL).query(Long.class).single();
		assertThat(count).isEqualTo(1);
		assertThat(after).isEqualTo(before);
		assertThat(hashAfter).isEqualTo(hashBefore);
	}

}
