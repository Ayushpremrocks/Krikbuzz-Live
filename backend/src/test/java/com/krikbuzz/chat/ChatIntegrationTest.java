package com.krikbuzz.chat;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;

import com.krikbuzz.TestcontainersConfiguration;
import com.krikbuzz.match.MatchRepository;
import com.krikbuzz.support.WsTestClient;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Fan chat over real HTTP, Redis and the WebSocket: the contract's checks, in its order. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
@TestPropertySource(properties = "krikbuzz.instance-id=chat-test")
class ChatIntegrationTest {

	private static final JsonMapper JSON = JsonMapper.builder().build();
	private static final Duration WAIT = Duration.ofSeconds(5);
	private static final String ABUSE = "you are a f*cking idiot";

	@LocalServerPort
	int port;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	StringRedisTemplate redis;

	@Autowired
	MatchRepository matchRepository;

	private final HttpClient http = HttpClient.newHttpClient();

	record Res(int status, JsonNode body, HttpResponse<String> raw) {
	}

	record Fan(long id, String token, String name) {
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
		return new Res(res.statusCode(), res.body().isBlank() ? JSON.nullNode() : JSON.readTree(res.body()), res);
	}

	private Fan fan(String name) throws Exception {
		String body = JSON.createObjectNode().put("email", "c-" + UUID.randomUUID() + "@example.com")
			.put("password", "password123").put("name", name).toString();
		JsonNode res = call("POST", "/api/auth/signup", body, null).body();
		return new Fan(res.path("user").path("id").asLong(), res.path("token").asString(), name);
	}

	private Res say(Fan fan, String text) throws Exception {
		return call("POST", "/api/matches/demo/chat", JSON.createObjectNode().put("text", text).toString(),
				fan == null ? null : fan.token());
	}

	private static void assertError(Res res, int status, String code) {
		assertThat(res.status()).as(res.body().toString()).isEqualTo(status);
		assertThat(res.body().path("error").asString()).isEqualTo(code);
		assertThat(res.body().path("message").asString()).isNotBlank();
	}

	private long saved(Fan fan) {
		return jdbc.sql("SELECT count(*) FROM chat_messages WHERE user_id = :u").param("u", fan.id()).query(Long.class).single();
	}

	// ---- success and fan-out ----

	@Test
	void aMessageIsSavedReturned201AndPushedToEveryConnectedFan() throws Exception {
		Fan asha = fan("Asha");
		try (WsTestClient ws = WsTestClient.connect("ws://localhost:" + port + "/ws?matchId=demo")) {
			ws.nextOfType("caught_up", WAIT);
			Res res = say(asha, "  What a catch!  ");

			assertThat(res.status()).isEqualTo(201);
			assertThat(res.body().path("id").isIntegralNumber()).isTrue();
			assertThat(res.body().path("user").path("id").asLong()).isEqualTo(asha.id());
			assertThat(res.body().path("user").path("name").asString()).isEqualTo("Asha");
			assertThat(res.body().path("text").asString()).isEqualTo("What a catch!");
			assertThat(Instant.parse(res.body().path("createdAt").asString())).isBefore(Instant.now().plusSeconds(1));

			JsonNode pushed = ws.nextOfType("chat", WAIT);
			assertThat(pushed.path("id").asLong()).isEqualTo(res.body().path("id").asLong());
			assertThat(pushed.path("user").path("name").asString()).isEqualTo("Asha");
			assertThat(pushed.path("text").asString()).isEqualTo("What a catch!");
			assertThat(pushed.path("ts").isIntegralNumber()).isTrue();
			assertThat(pushed.has("seq")).as("only ball carries seq").isFalse();
		}
	}

	@Test
	void historyIsPublicNewestLastAndLimited() throws Exception {
		Fan fan = fan("Historian");
		for (String t : List.of("one", "two", "three")) {
			assertThat(say(fan, t).status()).isEqualTo(201);
		}
		Res res = call("GET", "/api/matches/demo/chat?limit=2", null, null);
		assertThat(res.status()).isEqualTo(200);
		List<String> texts = new ArrayList<>();
		res.body().path("messages").forEach(m -> texts.add(m.path("text").asString()));
		assertThat(texts).containsExactly("two", "three");
		assertThat(call("GET", "/api/matches/demo/chat", null, null).body().path("messages").size()).isPositive();
		for (String bad : List.of("0", "101", "-3", "ten")) {
			assertError(call("GET", "/api/matches/demo/chat?limit=" + bad, null, null), 400, "validation_failed");
		}
		assertError(call("GET", "/api/matches/nope/chat", null, null), 404, "not_found");
	}

	// ---- 1. auth ----

	@Test
	void withoutATokenIs401EvenWhenTheTextIsAlsoBad() throws Exception {
		assertError(say(null, "hello"), 401, "unauthorized");
		assertError(say(null, ""), 401, "unauthorized");
		assertError(call("POST", "/api/matches/demo/chat", "{\"text\":\"hi\"}", "not-a-token"), 401, "unauthorized");
	}

	// ---- 2. length ----

	@ParameterizedTest
	@ValueSource(strings = { "{\"text\":\"\"}", "{\"text\":\"   \\n\\t \"}", "{}", "{\"text\":null}", "not json", "" })
	void emptyOrMissingTextIs400(String body) throws Exception {
		Fan fan = fan("Quiet");
		assertError(call("POST", "/api/matches/demo/chat", body, fan.token()), 400, "validation_failed");
		assertThat(saved(fan)).isZero();
	}

	@Test
	void lengthIs1To280CharactersAfterTrimmingCountingEmojiAsOne() throws Exception {
		Fan fan = fan("Long");
		assertError(say(fan, "x".repeat(281)), 400, "validation_failed");
		assertThat(say(fan, "  " + "x".repeat(280) + "  ").status()).isEqualTo(201);
		assertThat(say(fan, "🏏".repeat(280)).status()).as("280 emoji are 560 UTF-16 units").isEqualTo(201);
		assertThat(say(fan, "a").status()).isEqualTo(201);
	}

	@Test
	void tooLongMessagesDoNotCountTowardTheRateLimit() throws Exception {
		Fan fan = fan("Rambler");
		for (int i = 0; i < 6; i++) {
			assertError(say(fan, "y".repeat(300)), 400, "validation_failed");
		}
		for (int i = 0; i < 5; i++) {
			assertThat(say(fan, "msg " + i).status()).isEqualTo(201);
		}
	}

	// ---- 3. rate limit ----

	@Test
	void theSixthMessageInTenSecondsIs429WithRetryAfter() throws Exception {
		Fan fan = fan("Spammer");
		for (int i = 0; i < 5; i++) {
			assertThat(say(fan, "go " + i).status()).isEqualTo(201);
		}
		Res sixth = say(fan, "go 5");
		assertError(sixth, 429, "rate_limited");
		long retry = Long.parseLong(sixth.raw().headers().firstValue("Retry-After").orElseThrow());
		assertThat(retry).isBetween(1L, 10L);
		assertThat(saved(fan)).isEqualTo(5);

		assertThat(say(fan("Someone else"), "hi").status()).as("the limit is per user").isEqualTo(201);
	}

	@Test
	void messagesModerationRejectsStillCountAndTheLimitIsCheckedBeforeModeration() throws Exception {
		Fan fan = fan("Angry");
		for (int i = 0; i < 3; i++) {
			assertError(say(fan, ABUSE), 422, "moderation_blocked");
		}
		assertThat(say(fan, "sorry").status()).isEqualTo(201);
		assertThat(say(fan, "really sorry").status()).isEqualTo(201);
		// Limited now: even abuse gets 429, because the limit is checked before moderation.
		assertError(say(fan, ABUSE), 429, "rate_limited");
		assertError(say(fan, "fine message"), 429, "rate_limited");
	}

	@Test
	void theLimitIsASlidingWindowOfTenSeconds() {
		AtomicLong now = new AtomicLong(1_000_000);
		Clock clock = new Clock() {
			@Override
			public Instant instant() {
				return Instant.ofEpochMilli(now.get());
			}

			@Override
			public java.time.ZoneId getZone() {
				return ZoneOffset.UTC;
			}

			@Override
			public Clock withZone(java.time.ZoneId zone) {
				return this;
			}
		};
		ChatRateLimiter limiter = new ChatRateLimiter(new com.krikbuzz.common.SlidingWindowLimiter(redis, clock));
		long user = 900_000 + (long) (Math.random() * 1000);
		for (int i = 0; i < 5; i++) {
			assertThat(limiter.tryAcquire("demo", user)).isZero();
			now.addAndGet(1000); // messages at 0, 1, 2, 3, 4 s
		}
		assertThat(limiter.tryAcquire("demo", user)).as("at 5 s: wait for the 0 s one to expire").isEqualTo(5000);
		now.set(1_000_000 + 10_001); // the first has left the window, the other four have not
		assertThat(limiter.tryAcquire("demo", user)).isZero();
		assertThat(limiter.tryAcquire("demo", user)).isPositive();
		now.addAndGet(5_000); // 15 s: all but the last one (at 10 s) are gone
		for (int i = 0; i < 4; i++) {
			assertThat(limiter.tryAcquire("demo", user)).isZero();
		}
		assertThat(limiter.tryAcquire("demo", user)).isPositive();
	}

	@Test
	void aConcurrentBurstLetsExactlyFiveThrough() throws Exception {
		Fan fan = fan("Burst");
		List<Future<Integer>> results = new ArrayList<>();
		try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
			for (int i = 0; i < 20; i++) {
				int n = i;
				results.add(pool.submit(() -> say(fan, "burst " + n).status()));
			}
		}
		List<Integer> statuses = new ArrayList<>();
		for (Future<Integer> r : results) {
			statuses.add(r.get());
		}
		assertThat(statuses.stream().filter(s -> s == 201).count()).isEqualTo(5);
		assertThat(statuses.stream().filter(s -> s == 429).count()).isEqualTo(15);
		assertThat(saved(fan)).isEqualTo(5);
	}

	// ---- 4. moderation ----

	@ParameterizedTest
	@ValueSource(strings = { ABUSE, "madarchod umpire", "चूतिया", "i will kill you", "f u c k" })
	void abuseIs422AndIsNeitherSavedNorPublished(String text) throws Exception {
		Fan fan = fan("Rude");
		try (WsTestClient ws = WsTestClient.connect("ws://localhost:" + port + "/ws?matchId=demo")) {
			ws.nextOfType("caught_up", WAIT);
			assertError(say(fan, text), 422, "moderation_blocked");
			assertThat(saved(fan)).isZero();
			assertThat(say(fan, "marker").status()).isEqualTo(201);
			JsonNode next = ws.nextOfType("chat", WAIT);
			assertThat(next.path("text").asString()).as("the blocked message never reached fans").isEqualTo("marker");
		}
	}

	@Test
	void anUnknownMatchIs404() throws Exception {
		assertError(call("POST", "/api/matches/nope/chat", "{\"text\":\"hi\"}", fan("Lost").token()), 404, "not_found");
	}

	@Test
	void chatIsPrunedWithTheEditionsThatAreNoLongerKept() throws Exception {
		Fan fan = fan("Archivist");
		for (int edition = 1; edition <= 5; edition++) {
			jdbc.sql("""
					INSERT INTO chat_messages (match_id, edition, user_id, text, created_at)
					VALUES ('demo', :e, :u, :t, now())""").param("e", edition).param("u", fan.id()).param("t", "e" + edition)
				.update();
		}
		matchRepository.pruneEditionsBefore("demo", 3); // a new edition 5 keeps 3, 4 and 5
		assertThat(jdbc.sql("SELECT edition FROM chat_messages WHERE user_id = :u ORDER BY edition").param("u", fan.id())
			.query(Integer.class).list()).containsExactly(3, 4, 5);
	}

	@Test
	void controlCharactersAreFlattened() throws Exception {
		Res res = say(fan("Tidy"), "line one\nline\u0000two");
		assertThat(res.status()).isEqualTo(201);
		assertThat(res.body().path("text").asString()).isEqualTo("line one line two");
	}

}
