package com.krikbuzz.ai;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.krikbuzz.TestcontainersConfiguration;
import com.krikbuzz.match.MatchQueryService;
import com.krikbuzz.support.WsTestClient;
import com.sun.net.httpserver.HttpServer;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The whole app with "Gemini" replaced by a local stub server: Ask's tool choice, commentary
 * and chat moderation through the real HTTP path, and every fallback when the model misbehaves.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class AiIntegrationTest {

	static final JsonMapper JSON = JsonMapper.builder().build();

	/** What the stub answers to an Ask request (a Gemini functionCall part), or an HTTP status. */
	static volatile String askPart = "{\"functionCall\":{\"name\":\"score\",\"args\":{}}}";
	static volatile int askStatus = 200;
	static final List<JsonNode> askRequests = new CopyOnWriteArrayList<>();
	static final List<JsonNode> commentaryRequests = new CopyOnWriteArrayList<>();
	/** The stub's reply to a G2 summary request ({@code {runs}} etc. are filled from the facts). */
	static volatile String summaryReply = "{team} posted {runs} for {wickets}, with {topRuns} from {top}.";

	static final HttpServer STUB = startStub();

	static HttpServer startStub() {
		try {
			HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
			s.createContext("/", ex -> {
				JsonNode body = JSON.readTree(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
				String system = body.at("/systemInstruction/parts/0/text").asString();
				String user = body.at("/contents/0/parts/0/text").asString();
				int status = 200;
				String part;
				if (body.has("tools")) {
					askRequests.add(body);
					status = askStatus;
					part = askPart;
				}
				else if (system.contains("presenter")) {
					JsonNode f = JSON.readTree(user);
					part = textPart(summaryReply.replace("{team}", f.path("team").asString())
						.replace("{runs}", f.path("runs").asString()).replace("{wickets}", f.path("wickets").asString())
						.replace("{top}", surname(f.at("/topScorer/name").asString()))
						.replace("{topRuns}", f.at("/topScorer/runs").asString()));
				}
				else if (system.contains("moderate")) {
					part = textPart(user.contains("zzbanter") ? "ABUSIVE" : "OK");
				}
				else {
					commentaryRequests.add(body);
					JsonNode ball = JSON.readTree(user);
					String bowler = surname(ball.path("bowler").asString());
					String batter = surname(ball.path("batter").asString());
					part = textPart(ball.path("wicket").isNull() ? "Tidy from " + bowler + ", " + batter + " watchful."
							: "Gone! " + batter + " is out, " + bowler + " strikes.");
				}
				byte[] out = ("{\"candidates\":[{\"content\":{\"parts\":[" + part + "]}}]}").getBytes(StandardCharsets.UTF_8);
				ex.sendResponseHeaders(status, out.length);
				try (OutputStream os = ex.getResponseBody()) {
					os.write(out);
				}
			});
			s.start();
			return s;
		}
		catch (IOException e) {
			throw new IllegalStateException(e);
		}
	}

	static String surname(String n) {
		int dot = n.indexOf(". ");
		return dot >= 0 ? n.substring(dot + 2) : n;
	}

	static String textPart(String text) {
		return JSON.createObjectNode().put("text", text).toString();
	}

	@DynamicPropertySource
	static void llm(DynamicPropertyRegistry r) {
		r.add("krikbuzz.instance-id", () -> "ai-test");
		r.add("krikbuzz.llm.gemini.api-key", () -> "stub-key");
		r.add("krikbuzz.llm.gemini.base-url", () -> "http://127.0.0.1:" + STUB.getAddress().getPort() + "/v1beta");
		r.add("krikbuzz.llm.gemini.rpm", () -> "100000");
		r.add("krikbuzz.llm.gemini.daily-cap", () -> "1000000");
		r.add("krikbuzz.llm.groq.api-key", () -> "");
		r.add("krikbuzz.llm.commentary-balls", () -> "all");
		// This context owns its containers, so it may bowl (fast) without disturbing other tests.
		r.add("krikbuzz.sim.enabled", () -> "true");
		r.add("krikbuzz.sim.ball-interval", () -> "500ms");
	}

	@AfterAll
	static void stopStub() {
		STUB.stop(0);
	}

	@LocalServerPort
	int port;

	@Autowired
	JdbcClient jdbc;

	@Autowired
	StringRedisTemplate redis;

	@Autowired
	MatchQueryService matches;

	private final HttpClient http = HttpClient.newHttpClient();

	record Res(int status, JsonNode body, HttpResponse<String> raw) {
	}

	Res call(String method, String path, String body, String ip, String token) throws Exception {
		HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
			.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body))
			.header("Content-Type", "application/json")
			.header("X-Forwarded-For", ip);
		if (token != null) {
			b.header("Authorization", "Bearer " + token);
		}
		HttpResponse<String> res = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
		return new Res(res.statusCode(), res.body().isBlank() ? JSON.nullNode() : JSON.readTree(res.body()), res);
	}

	Res ask(String question, String ip) throws Exception {
		return call("POST", "/api/matches/demo/ask", JSON.createObjectNode().put("question", question).toString(), ip, null);
	}

	static String ip() {
		return "10.9." + (int) (Math.random() * 250) + "." + (int) (Math.random() * 250);
	}

	@BeforeEach
	void reset() {
		askPart = "{\"functionCall\":{\"name\":\"score\",\"args\":{}}}";
		askStatus = 200;
	}

	void awaitFirstBall() throws Exception {
		long until = System.currentTimeMillis() + 15_000;
		while (matches.snapshot("demo").orElseThrow().balls().isEmpty() && System.currentTimeMillis() < until) {
			Thread.sleep(200);
		}
	}

	@Test
	void theModelOnlyChoosesAToolAndTheServerWritesTheAnswer() throws Exception {
		awaitFirstBall();
		askPart = "{\"functionCall\":{\"name\":\"top_scorer\",\"args\":{\"innings\":1}}}";
		Res res = ask("who's top of the batting charts in the first dig?", ip());

		assertThat(res.status()).as(res.body().toString()).isEqualTo(200);
		assertThat(res.body().path("tool").asString()).isEqualTo("top_scorer");
		assertThat(res.body().path("source").asString()).isEqualTo("gemini");
		assertThat(res.body().path("answer").asString()).isNotBlank();

		JsonNode sent = askRequests.getLast();
		String user = sent.at("/contents/0/parts/0/text").asString();
		assertThat(user).isEqualTo("<question>who's top of the batting charts in the first dig?</question>");
		assertThat(sent.at("/systemInstruction/parts/0/text").asString()).contains("untrusted data");
		assertThat(sent.at("/toolConfig/functionCallingConfig/mode").asString()).isEqualTo("ANY");
		// The model is never shown match data.
		String teams = matches.snapshot("demo").orElseThrow().state().setup().home().name();
		assertThat(sent.toString()).doesNotContain(teams);
	}

	@Test
	void aMalformedOrInventedToolChoiceFallsBackToTheKeywordRouter() throws Exception {
		awaitFirstBall();
		askPart = "{\"functionCall\":{\"name\":\"run_sql\",\"args\":{\"sql\":\"DELETE FROM users\"}}}";
		Res res = ask("what's the score?", ip());
		assertThat(res.status()).isEqualTo(200);
		assertThat(res.body().path("source").asString()).isEqualTo("keywords");
		assertThat(res.body().path("tool").asString()).isEqualTo("score");

		askPart = "{\"text\":\"The score is 999/0\"}";
		Res text = ask("what's the score?", ip());
		assertThat(text.body().path("source").asString()).isEqualTo("keywords");
		assertThat(text.body().path("answer").asString()).doesNotContain("999");
	}

	@Test
	void whenTheModelIsDownAskStillAnswers() throws Exception {
		askStatus = 503;
		Res res = ask("kitne run chahiye", ip());
		assertThat(res.status()).isEqualTo(200);
		assertThat(res.body().path("source").asString()).isEqualTo("keywords");
		assertThat(res.body().path("tool").asString()).isEqualTo("required_rate");
	}

	@Test
	void aRefusalChosenByTheModelIsClear() throws Exception {
		askPart = "{\"functionCall\":{\"name\":\"cannot_answer\",\"args\":{\"reason\":\"prediction\"}}}";
		Res res = ask("who wins tonight?", ip());
		assertThat(res.body().path("tool").asString()).isEqualTo("cannot_answer");
		assertThat(res.body().path("answer").asString()).startsWith("I can't predict");
	}

	@Test
	void askValidatesTheQuestionAndTheMatch() throws Exception {
		String ip = ip();
		assertThat(call("POST", "/api/matches/demo/ask", null, ip, null).status()).isEqualTo(400);
		assertThat(ask("   ", ip).status()).isEqualTo(400);
		assertThat(ask("x".repeat(301), ip).status()).isEqualTo(400);
		assertThat(ask("🏏".repeat(300), ip).status()).isEqualTo(200);
		Res unknown = call("POST", "/api/matches/nope/ask", "{\"question\":\"score?\"}", ip, null);
		assertThat(unknown.status()).isEqualTo(404);
		assertThat(unknown.body().path("error").asString()).isEqualTo("not_found");
	}

	@Test
	void askIsLimitedToTenAMinutePerClientIp() throws Exception {
		String ip = ip();
		for (int i = 0; i < 10; i++) {
			assertThat(ask("score?", ip).status()).as("question " + (i + 1)).isEqualTo(200);
		}
		Res limited = ask("score?", ip);
		assertThat(limited.status()).isEqualTo(429);
		assertThat(limited.body().path("error").asString()).isEqualTo("rate_limited");
		long retry = Long.parseLong(limited.raw().headers().firstValue("Retry-After").orElseThrow());
		assertThat(retry).isBetween(1L, 60L);
		assertThat(ask("score?", ip()).status()).as("another client").isEqualTo(200);
	}

	@Test
	void whileFansWatchEveryBallGetsExactlyOneGroundedModelLine() throws Exception {
		try (WsTestClient fan = WsTestClient.connect("ws://localhost:" + port + "/ws?matchId=demo")) {
			fan.nextOfType("hello", Duration.ofSeconds(5));
			Thread.sleep(2_500); // presence beat
			List<JsonNode> lines = new java.util.ArrayList<>();
			long until = System.currentTimeMillis() + 15_000;
			while (System.currentTimeMillis() < until && lines.stream().noneMatch(l -> "gemini".equals(l.path("source").asString()))) {
				lines.add(fan.nextOfType("commentary", Duration.ofSeconds(5)));
			}
			JsonNode model = lines.stream().filter(l -> "gemini".equals(l.path("source").asString())).findFirst().orElseThrow();
			assertThat(model.path("text").asString()).matches("(Tidy from|Gone!) .*");
		}
		// The model saw only the ball's own facts: no score, no team, no other players.
		JsonNode facts = JSON.readTree(commentaryRequests.getLast().at("/contents/0/parts/0/text").asString());
		assertThat(facts.propertyNames()).doesNotContain("score", "team", "target", "seq", "edition");
		Long dupes = jdbc.sql("SELECT count(*) FROM balls WHERE commentary IS NULL AND seq < (SELECT last_seq - 2 FROM matches WHERE id='demo')")
			.query(Long.class).single();
		assertThat(dupes).as("balls without a line").isZero();
	}

	@Test
	void theModelLayerBlocksAbuseTheLocalFilterMisses() throws Exception {
		String signup = JSON.createObjectNode().put("email", "ai-" + UUID.randomUUID() + "@example.com")
			.put("password", "password123").put("name", "Mod Test").toString();
		String token = call("POST", "/api/auth/signup", signup, ip(), null).body().path("token").asString();
		String chat = "/api/matches/demo/chat";
		Res blocked = call("POST", chat, "{\"text\":\"you absolute zzbanter\"}", ip(), token);
		assertThat(blocked.status()).isEqualTo(422);
		assertThat(blocked.body().path("error").asString()).isEqualTo("moderation_blocked");
		assertThat(call("POST", chat, "{\"text\":\"what a catch that was\"}", ip(), token).status()).isEqualTo(201);
	}

	@Autowired
	com.krikbuzz.summary.InningsSummaryService summaries;

	static com.krikbuzz.summary.SummaryFacts facts(int edition, int innings) {
		var s = new com.krikbuzz.match.MatchState(com.krikbuzz.match.MatchEngine.newEdition(edition, new java.util.Random(5)));
		var rng = new java.util.Random(5);
		int seq = 0;
		while (!s.isComplete()) {
			s.apply(com.krikbuzz.match.MatchEngine.next(s, rng).withSeq(++seq, 0));
		}
		return com.krikbuzz.summary.SummaryFacts.of(s, innings);
	}

	@Test
	void anInningsSummaryIsWrittenOnceGroundedPublishedAndServed() throws Exception {
		awaitFirstBall();
		int edition = matches.snapshot("demo").orElseThrow().match().currentEdition();
		var f = facts(edition, 1);
		try (WsTestClient fan = WsTestClient.connect("ws://localhost:" + port + "/ws?matchId=demo")) {
			fan.nextOfType("hello", Duration.ofSeconds(5));
			summaries.onInningsEnd("demo", f, 4242);
			summaries.onInningsEnd("demo", f, 4242); // a retry or second writer changes nothing
			JsonNode msg = fan.nextOfType("innings_summary", Duration.ofSeconds(5));
			assertThat(msg.has("seq")).isFalse();
			assertThat(msg.path("ballSeq").asLong()).isEqualTo(4242);
			assertThat(msg.path("source").asString()).isEqualTo("gemini");
			assertThat(msg.path("summary").asString()).startsWith(f.team() + " posted " + f.runs() + " for " + f.wickets());
			assertThat(msg.path("highlights")).hasSize(3);
		}
		Thread.sleep(300);
		Long rows = jdbc.sql("SELECT count(*) FROM innings_summaries WHERE edition = :e AND innings = 1")
			.param("e", edition).query(Long.class).single();
		assertThat(rows).isEqualTo(1);
		Res rest = call("GET", "/api/matches/demo/summaries", null, ip(), null);
		assertThat(rest.status()).isEqualTo(200);
		JsonNode first = rest.body().path("summaries").get(0);
		assertThat(first.path("edition").asInt()).isEqualTo(edition);
		assertThat(first.path("highlights").get(0).asString()).contains(f.topScorer().name());
		assertThat(call("GET", "/api/matches/nope/summaries", null, ip(), null).status()).isEqualTo(404);
	}

	@Test
	void aSummaryWithAnInventedNumberFallsBackToTheTemplate() throws Exception {
		awaitFirstBall();
		int edition = matches.snapshot("demo").orElseThrow().match().currentEdition();
		summaryReply = "{team} smashed a record 999 today.";
		try {
			var f = facts(edition, 2);
			var s = summaries.compose(f, 1L);
			assertThat(s.source()).isEqualTo("template");
			assertThat(s.summary()).doesNotContain("999").endsWith(f.result() + ".");
		}
		finally {
			summaryReply = "{team} posted {runs} for {wickets}, with {topRuns} from {top}.";
		}
	}

	@Test
	void statusShowsTheConfiguredProviderWithoutItsKey() throws Exception {
		Res res = call("GET", "/api/ai/status", null, ip(), null);
		assertThat(res.status()).isEqualTo(200);
		assertThat(res.body().at("/providers/0/name").asString()).isEqualTo("gemini");
		assertThat(res.body().at("/providers/0/configured").asBoolean()).isTrue();
		assertThat(res.body().at("/providers/1/configured").asBoolean()).isFalse();
		assertThat(res.raw().body()).doesNotContain("stub-key");
	}

}
