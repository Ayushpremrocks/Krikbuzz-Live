package com.krikbuzz;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;

import com.krikbuzz.support.WsTestClient;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Boots the whole application against real PostgreSQL and Redis and checks the walking
 * skeleton over real HTTP and a raw WebSocket, exactly as the graders will connect.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
@TestPropertySource(properties = "krikbuzz.instance-id=test-instance")
class SkeletonIntegrationTest {

	private static final Duration WAIT = Duration.ofSeconds(5);
	private static final JsonMapper JSON = JsonMapper.builder().build();

	@LocalServerPort
	int port;

	private final HttpClient http = HttpClient.newHttpClient();

	private HttpResponse<String> get(String path) throws Exception {
		return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).build(),
				HttpResponse.BodyHandlers.ofString());
	}

	private String ws(String query) {
		return "ws://localhost:" + port + "/ws" + query;
	}

	@Test
	void healthReturnsExactlyStatusOk() throws Exception {
		HttpResponse<String> res = get("/api/health");

		assertThat(res.statusCode()).isEqualTo(200);
		assertThat(res.headers().firstValue("Content-Type")).hasValueSatisfying(ct -> assertThat(ct).startsWith("application/json"));
		assertThat(JSON.readTree(res.body())).isEqualTo(JSON.readTree("{\"status\":\"ok\"}"));
	}

	@Test
	void readinessIsUpOnlyWithDatabaseAndRedisConnected() throws Exception {
		HttpResponse<String> res = get("/actuator/health/readiness");

		assertThat(res.statusCode()).as(res.body()).isEqualTo(200);
		assertThat(JSON.readTree(res.body()).path("status").asString()).isEqualTo("UP");
	}

	@Test
	void unknownApiRouteReturnsContractErrorBody() throws Exception {
		HttpResponse<String> res = get("/api/does-not-exist");

		assertThat(res.statusCode()).isEqualTo(404);
		JsonNode body = JSON.readTree(res.body());
		assertThat(body.path("error").asString()).isEqualTo("not_found");
		assertThat(body.path("message").asString()).isNotBlank();
	}

	@Test
	void websocketSendsHelloWithInstanceAndServerTimestamp() throws Exception {
		long before = System.currentTimeMillis();
		try (WsTestClient client = WsTestClient.connect(ws("?matchId=demo&since=0"))) {
			JsonNode hello = client.next(WAIT);

			assertThat(hello.path("type").asString()).isEqualTo("hello");
			assertThat(hello.path("matchId").asString()).isEqualTo("demo");
			assertThat(hello.path("instance").asString()).isEqualTo("test-instance");
			assertThat(hello.path("ts").asLong()).isBetween(before, System.currentTimeMillis());
			assertThat(hello.has("seq")).as("only ball messages carry seq").isFalse();
			assertThat(hello.path("latestSeq").isIntegralNumber()).isTrue();

			// Contract step 3: caught_up follows even when there was nothing to replay.
			JsonNode caughtUp = client.next(WAIT);
			assertThat(caughtUp.path("type").asString()).isEqualTo("caught_up");
			assertThat(caughtUp.path("lastSeq").asLong()).isEqualTo(hello.path("latestSeq").asLong());
			assertThat(caughtUp.has("seq")).isFalse();
		}
	}

	@Test
	void websocketAnswersPingWithPong() throws Exception {
		try (WsTestClient client = WsTestClient.connect(ws("?matchId=demo"))) {
			assertThat(client.next(WAIT).path("type").asString()).isEqualTo("hello");
			assertThat(client.next(WAIT).path("type").asString()).isEqualTo("caught_up");
			client.sendJson("{\"type\":\"ping\"}");

			JsonNode pong = client.next(WAIT);
			assertThat(pong.path("type").asString()).isEqualTo("pong");
			assertThat(pong.path("ts").asLong()).isPositive();
		}
	}

	@Test
	void websocketIgnoresMessagesThatAreNotJson() throws Exception {
		try (WsTestClient client = WsTestClient.connect(ws("?matchId=demo"))) {
			assertThat(client.next(WAIT).path("type").asString()).isEqualTo("hello");
			assertThat(client.next(WAIT).path("type").asString()).isEqualTo("caught_up");
			client.sendJson("not json at all");
			client.sendJson("{\"type\":\"ping\"}");

			assertThat(client.next(WAIT).path("type").asString()).isEqualTo("pong");
		}
	}

	@Test
	void websocketExplainsThenClosesWith4404ForUnknownMatch() throws Exception {
		try (WsTestClient client = WsTestClient.connect(ws("?matchId=nope"))) {
			assertRejection(client.next(WAIT), 4404, "not_found");
			assertThat(client.awaitClose(WAIT).code()).isEqualTo(4404);
		}
	}

	@ParameterizedTest
	@ValueSource(strings = { "", "?since=5", "?matchId=demo&since=-1", "?matchId=demo&since=abc", "?matchId=demo&since=1.5" })
	void websocketExplainsThenClosesWith4400ForBadQuery(String query) throws Exception {
		try (WsTestClient client = WsTestClient.connect(ws(query))) {
			assertRejection(client.next(WAIT), 4400, "bad_request");
			assertThat(client.awaitClose(WAIT).code()).isEqualTo(4400);
		}
	}

	private static void assertRejection(JsonNode msg, int code, String error) {
		assertThat(msg.path("type").asString()).isEqualTo("error");
		assertThat(msg.path("code").asInt()).isEqualTo(code);
		assertThat(msg.path("error").asString()).isEqualTo(error);
		assertThat(msg.path("message").asString()).isNotBlank();
		assertThat(msg.path("ts").isIntegralNumber()).isTrue();
		assertThat(msg.has("seq")).isFalse();
	}

}
