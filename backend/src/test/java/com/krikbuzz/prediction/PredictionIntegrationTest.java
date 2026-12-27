package com.krikbuzz.prediction;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Function;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;

import com.krikbuzz.TestcontainersConfiguration;
import com.krikbuzz.match.Ball;
import com.krikbuzz.match.BallWriter;
import com.krikbuzz.match.MatchEngine;
import com.krikbuzz.match.MatchState;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Locking, scoring and the leaderboard over real HTTP and PostgreSQL. The simulator is off; the
 * test bowls with {@link BallWriter} itself (the production write path) using crafted deliveries,
 * so every over boundary is exactly where the test wants it. Each test starts a fresh edition.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
@TestPropertySource(properties = "krikbuzz.instance-id=prediction-test")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class PredictionIntegrationTest {

	private static final JsonMapper JSON = JsonMapper.builder().build();
	private static final String MATCH = "demo";

	/** Bowling state survives across tests (seq never resets); each test abandons into a new edition. */
	private static MatchState state;
	private static long lastSeq;
	private static int edition;
	private static final Random RNG = new Random(11);

	@LocalServerPort
	int port;

	@Autowired
	BallWriter writer;

	@Autowired
	PredictionRepository predictions;

	@Autowired
	JdbcClient jdbc;

	private final HttpClient http = HttpClient.newHttpClient();

	record Res(int status, JsonNode body) {
	}

	record Fan(long id, String token, String name) {
	}

	// ---- HTTP helpers ----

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
		return new Res(res.statusCode(), res.body().isBlank() ? JSON.nullNode() : JSON.readTree(res.body()));
	}

	private Fan fan(String name) throws Exception {
		String body = JSON.createObjectNode().put("email", "p-" + UUID.randomUUID() + "@example.com")
			.put("password", "password123").put("name", name).toString();
		JsonNode res = call("POST", "/api/auth/signup", body, null).body();
		return new Fan(res.path("user").path("id").asLong(), res.path("token").asString(), name);
	}

	private Res predict(Fan fan, int innings, int over, String bucket) throws Exception {
		String body = JSON.createObjectNode().put("innings", innings).put("over", over).put("bucket", bucket).toString();
		return call("POST", "/api/matches/demo/predictions", body, fan == null ? null : fan.token());
	}

	private static void assertError(Res res, int status, String code) {
		assertThat(res.status()).as(res.body().toString()).isEqualTo(status);
		assertThat(res.body().path("error").asString()).isEqualTo(code);
		assertThat(res.body().path("message").asString()).isNotBlank();
	}

	// ---- bowling helpers (the simulator's write path, with chosen outcomes) ----

	private BallWriter.Written bowl(Function<MatchState, Ball> delivery) {
		boolean newEdition = state == null || state.isComplete();
		if (newEdition) {
			state = new MatchState(MatchEngine.newEdition(edition + 1, RNG));
		}
		BallWriter.Written w = writer.write(MATCH, lastSeq, state, delivery.apply(state), newEdition, 3);
		lastSeq = w.ball().seq();
		edition = state.setup().edition();
		return w;
	}

	private static Ball runs(MatchState s, int runs) {
		Ball d = MatchEngine.next(s, RNG);
		return new Ball(0, d.edition(), d.innings(), d.over(), s.legalInOver() + 1, true, d.batter(), d.nonStriker(),
				d.bowler(), runs, null, 0, null, null, null, false, 0);
	}

	private static Ball wide(MatchState s) {
		Ball d = MatchEngine.next(s, RNG);
		return new Ball(0, d.edition(), d.innings(), d.over(), s.legalInOver(), false, d.batter(), d.nonStriker(),
				d.bowler(), 0, "wide", 1, null, null, null, false, 0);
	}

	private static Ball wicket(MatchState s) {
		Ball d = MatchEngine.next(s, RNG);
		return new Ball(0, d.edition(), d.innings(), d.over(), s.legalInOver() + 1, true, d.batter(), d.nonStriker(),
				d.bowler(), 0, null, 0, "bowled", d.batter(), null, false, 0);
	}

	/** Bowls a whole over of the given runs per legal ball (plus optional leading wides). */
	private List<BallWriter.Written> over(int wides, int... legalRuns) {
		List<BallWriter.Written> out = new ArrayList<>();
		for (int i = 0; i < wides; i++) {
			out.add(bowl(PredictionIntegrationTest::wide));
		}
		for (int r : legalRuns) {
			out.add(bowl(s -> runs(s, r)));
		}
		return out;
	}

	private Map<Long, JsonNode> rowsByUser(int innings, int over) {
		Map<Long, JsonNode> rows = new ConcurrentHashMap<>();
		jdbc.sql("""
				SELECT user_id, status, points, actual_runs FROM predictions
				WHERE match_id = 'demo' AND edition = :e AND innings = :i AND over_no = :o""")
			.param("e", edition).param("i", innings).param("o", over)
			.query((rs, n) -> Map.entry(rs.getLong("user_id"), (JsonNode) JSON.createObjectNode()
				.put("status", rs.getString("status")).put("points", rs.getInt("points"))
				.put("actualRuns", rs.getInt("actual_runs"))))
			.list()
			.forEach(e -> rows.put(e.getKey(), e.getValue()));
		return rows;
	}

	@BeforeEach
	void startFreshEdition() {
		if (state != null && !state.isComplete()) {
			writer.abandon(MATCH, state, lastSeq);
		}
	}

	// ---- making predictions ----

	@Test
	@Order(1)
	void beforeTheFirstBallEverAPredictionBindsToEditionOneAndIsPending() throws Exception {
		Fan asha = fan("Asha");
		Res res = predict(asha, 1, 1, "6-10");

		assertThat(res.status()).isEqualTo(201);
		assertThat(res.body().path("id").isIntegralNumber()).isTrue();
		assertThat(res.body().path("edition").asInt()).isEqualTo(1);
		assertThat(res.body().path("innings").asInt()).isEqualTo(1);
		assertThat(res.body().path("over").asInt()).isEqualTo(1);
		assertThat(res.body().path("bucket").asString()).isEqualTo("6-10");
		assertThat(res.body().path("status").asString()).isEqualTo("pending");
	}

	@Test
	void aSecondPredictionForTheSameOverIs409EvenWithAnotherBucket() throws Exception {
		Fan fan = fan("Dup");
		assertThat(predict(fan, 1, 3, "0-5").status()).isEqualTo(201);
		assertError(predict(fan, 1, 3, "0-5"), 409, "conflict");
		assertError(predict(fan, 1, 3, "11+"), 409, "conflict");
		assertThat(predict(fan, 1, 4, "11+").status()).as("a different over is fine").isEqualTo(201);
		assertThat(predict(fan, 2, 3, "11+").status()).as("the same over of the other innings is fine").isEqualTo(201);
	}

	@Test
	void anOverLocksWithItsFirstDeliveryEvenWhenThatIsAWide() throws Exception {
		Fan fan = fan("Late");
		over(0, 1, 1, 1, 1, 1, 1);
		assertError(predict(fan, 1, 1, "6-10"), 409, "conflict");

		assertThat(predict(fan, 1, 2, "0-5").status()).as("over 2 has not started").isEqualTo(201);
		bowl(PredictionIntegrationTest::wide);
		assertError(predict(fan("Later"), 1, 2, "0-5"), 409, "conflict");
		assertThat(predict(fan, 1, 3, "0-5").status()).isEqualTo(201);
	}

	@Test
	void aPredictionNeedsAToken() throws Exception {
		assertError(predict(null, 1, 5, "0-5"), 401, "unauthorized");
	}

	@ParameterizedTest
	@ValueSource(strings = { """
			{"innings":1,"over":5,"bucket":"5-10"}""", """
			{"innings":1,"over":5,"bucket":"11"}""", """
			{"innings":1,"over":5,"bucket":" 6-10"}""", """
			{"innings":3,"over":5,"bucket":"0-5"}""", """
			{"innings":0,"over":5,"bucket":"0-5"}""", """
			{"innings":1,"over":0,"bucket":"0-5"}""", """
			{"innings":1,"over":21,"bucket":"0-5"}""", """
			{"over":5,"bucket":"0-5"}""", """
			{"innings":1,"bucket":"0-5"}""", """
			{"innings":1,"over":5}""", """
			{"innings":"one","over":5,"bucket":"0-5"}""", "not json", "" })
	void invalidPredictionsAre400(String body) throws Exception {
		Fan fan = fan("Bad");
		assertError(call("POST", "/api/matches/demo/predictions", body, fan.token()), 400, "validation_failed");
		assertThat(jdbc.sql("SELECT count(*) FROM predictions WHERE user_id = :u").param("u", fan.id())
			.query(Long.class).single()).isZero();
	}

	@Test
	void anUnknownMatchIs404() throws Exception {
		Fan fan = fan("Lost");
		String body = """
				{"innings":1,"over":5,"bucket":"0-5"}""";
		assertError(call("POST", "/api/matches/nope/predictions", body, fan.token()), 404, "not_found");
		assertError(call("GET", "/api/matches/nope/leaderboard", null, null), 404, "not_found");
		assertError(call("GET", "/api/matches/nope/predictions/open", null, null), 404, "not_found");
	}

	// ---- the lock race ----

	@Test
	void predictionsRacingTheOversFirstBallAreEitherAcceptedBeforeItOrRejected() throws Exception {
		over(0, 0, 0, 0, 0, 0); // five balls of over 1
		long q0 = System.nanoTime();
		bowl(s -> runs(s, 0)); // the sixth, with no load
		System.out.printf("lock race: an unloaded ball takes %d ms%n", (System.nanoTime() - q0) / 1_000_000);
		List<Fan> fans = new ArrayList<>();
		for (int i = 0; i < 40; i++) {
			fans.add(fan("Racer " + i));
		}
		call("GET", "/api/matches/demo/predictions/open", null, null); // warm the connection
		ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor();
		CountDownLatch go = new CountDownLatch(1);
		List<Future<Integer>> results = new ArrayList<>();
		// Predictions spread over 200 ms; the over's first ball lands in the middle of them.
		for (int i = 0; i < fans.size(); i++) {
			Fan f = fans.get(i);
			long delay = i * 5L;
			results.add(pool.submit(() -> {
				go.await();
				Thread.sleep(delay);
				return predict(f, 1, 2, "6-10").status();
			}));
		}
		Future<BallWriter.Written> firstBall = pool.submit(() -> {
			go.await();
			Thread.sleep(100);
			long t0 = System.nanoTime();
			BallWriter.Written w = bowl(s -> runs(s, 1)); // first ball of over 2: the lock
			System.out.printf("lock race: the locking ball's transaction took %d ms%n", (System.nanoTime() - t0) / 1_000_000);
			return w;
		});
		go.countDown();
		List<Integer> statuses = new ArrayList<>();
		for (Future<Integer> r : results) {
			statuses.add(r.get());
		}
		Instant lockedAt = Instant.ofEpochMilli(firstBall.get().ball().createdAt());
		pool.close();

		assertThat(statuses).allMatch(s -> s == 201 || s == 409);
		long accepted = statuses.stream().filter(s -> s == 201).count();
		System.out.printf("lock race: %d accepted before the first ball, %d rejected after it%n", accepted,
				statuses.size() - accepted);
		// The ball is not starved by the stream of predictions: it lands mid-burst, so requests on
		// both sides of it exist (100 ms of margin each way).
		assertThat(accepted).as("predictions sent before the ball").isPositive();
		assertThat(statuses.size() - accepted).as("predictions sent after the ball").isPositive();
		List<Instant> acceptedAt = jdbc.sql("""
				SELECT created_at FROM predictions WHERE match_id = 'demo' AND edition = :e AND innings = 1 AND over_no = 2""")
			.param("e", edition).query(OffsetDateTime.class).list().stream().map(OffsetDateTime::toInstant).toList();
		assertThat(acceptedAt).hasSize((int) accepted);
		// Ball times are whole milliseconds, so compare at that precision.
		assertThat(acceptedAt).as("no prediction was accepted after the over's first ball")
			.allMatch(at -> !at.truncatedTo(ChronoUnit.MILLIS).isAfter(lockedAt));

		// Every accepted prediction is scored when the over ends; none is left pending.
		over(0, 1, 1, 1, 1, 1);
		assertThat(rowsByUser(1, 2).values()).hasSize((int) accepted)
			.allMatch(r -> r.path("status").asString().equals("scored") && r.path("actualRuns").asInt() == 6
					&& r.path("points").asInt() == 10);
	}

	// ---- scoring ----

	@Test
	void anOverIsScoredOnAllItsRunsExtrasIncludedTenExactThreeAdjacentZeroOtherwise() throws Exception {
		Fan exact = fan("Exact");
		Fan near = fan("Near");
		Fan far = fan("Far");
		// The over will make 2 wides + 1+0+4+0+6+0 = 13 runs, so 11+ (0-5 is two buckets away).
		assertThat(predict(exact, 1, 1, "11+").status()).isEqualTo(201);
		assertThat(predict(near, 1, 1, "6-10").status()).isEqualTo(201);
		assertThat(predict(far, 1, 1, "0-5").status()).isEqualTo(201);

		List<BallWriter.Written> balls = over(2, 1, 0, 4, 0, 6, 0);
		Map<Long, JsonNode> rows = rowsByUser(1, 1);
		assertThat(rows.get(exact.id()).path("points").asInt()).isEqualTo(10);
		assertThat(rows.get(near.id()).path("points").asInt()).isEqualTo(3);
		assertThat(rows.get(far.id()).path("points").asInt()).isZero();
		assertThat(rows.values()).allMatch(r -> r.path("actualRuns").asInt() == 13 && "scored".equals(r.path("status").asString()));

		// The last ball announced the score; the first locked the over and opened the next.
		List<JsonNode> lastMessages = parse(balls.getLast());
		JsonNode scored = lastMessages.stream().filter(m -> "prediction_scored".equals(m.path("type").asString())).findFirst().orElseThrow();
		assertThat(scored.path("runs").asInt()).isEqualTo(13);
		assertThat(scored.path("bucket").asString()).isEqualTo("11+");
		assertThat(scored.path("over").asInt()).isEqualTo(1);
		assertThat(scored.path("ballSeq").asLong()).isEqualTo(balls.getLast().ball().seq());
		assertThat(balls.getLast().leaderboardChanged()).isTrue();
		List<JsonNode> firstMessages = parse(balls.getFirst());
		assertThat(firstMessages).filteredOn(m -> "prediction_window".equals(m.path("type").asString()))
			.extracting(m -> m.path("over").asInt() + ":" + m.path("status").asString())
			.containsExactly("1:locked", "2:open");
		for (BallWriter.Written w : balls) {
			assertThat(parse(w)).filteredOn(m -> !"ball".equals(m.path("type").asString()))
				.allMatch(m -> !m.has("seq") && m.has("ballSeq"));
		}

		// Scoring is idempotent: running it again changes nothing.
		assertThat(predictions.scoreOver(MATCH, edition, 1, 1, 13, Instant.now())).isZero();
		assertThat(predictions.scoreOver(MATCH, edition, 1, 1, 0, Instant.now())).isZero();
		assertThat(rowsByUser(1, 1).get(exact.id()).path("points").asInt()).isEqualTo(10);
	}

	@Test
	void anInningsEndingMidOverScoresThatOverOnRunsMadeAndVoidsOversThatNeverStart() throws Exception {
		Fan fan = fan("Collapse");
		assertThat(predict(fan, 1, 2, "0-5").status()).isEqualTo(201); // will be cut short
		assertThat(predict(fan, 1, 3, "11+").status()).isEqualTo(201); // never starts
		assertThat(predict(fan, 2, 1, "0-5").status()).isEqualTo(201); // the chase, still pending

		bowl(s -> runs(s, 6)); // over 1: a six, then five wickets
		for (int i = 0; i < 10; i++) {
			bowl(PredictionIntegrationTest::wicket); // all out at 1.5, inside over 2
		}
		assertThat(state.current().number).isEqualTo(2);

		assertThat(rowsByUser(1, 2).get(fan.id()).path("status").asString()).isEqualTo("scored");
		assertThat(rowsByUser(1, 2).get(fan.id()).path("actualRuns").asInt()).isZero();
		assertThat(rowsByUser(1, 2).get(fan.id()).path("points").asInt()).isEqualTo(10);
		assertThat(rowsByUser(1, 3).get(fan.id()).path("status").asString()).isEqualTo("void");
		assertThat(rowsByUser(1, 3).get(fan.id()).path("points").asInt()).isZero();
		assertThat(rowsByUser(2, 1).get(fan.id()).path("status").asString()).isEqualTo("pending");

		// The first innings is closed: even its overs that never started can't be predicted now.
		assertError(predict(fan("Too late"), 1, 15, "0-5"), 409, "conflict");
		Res open = call("GET", "/api/matches/demo/predictions/open", null, fan.token());
		assertThat(open.body().path("innings").asInt()).isEqualTo(2);
		assertThat(open.body().path("over").asInt()).isEqualTo(1);
		assertThat(open.body().path("myPrediction").path("bucket").asString()).isEqualTo("0-5");
	}

	@Test
	void anAbandonedEditionVoidsWhatIsPendingAndPredictionsMoveToTheNextEdition() throws Exception {
		Fan fan = fan("Abandoned");
		over(0, 1, 1, 1); // over 1 in progress
		int abandoned = edition;
		Res during = predict(fan, 1, 2, "6-10");
		assertThat(during.body().path("edition").asInt()).isEqualTo(abandoned);

		List<String> messages = writer.abandon(MATCH, state, lastSeq);
		assertThat(rowsByUser(1, 2).get(fan.id()).path("status").asString()).isEqualTo("void");
		assertThat(messages.stream().map(JSON::readTree).map(m -> m.path("type").asString())).contains("prediction_window");

		Res after = predict(fan, 1, 2, "6-10");
		assertThat(after.status()).isEqualTo(201);
		assertThat(after.body().path("edition").asInt()).isEqualTo(abandoned + 1);
		Res open = call("GET", "/api/matches/demo/predictions/open", null, null);
		assertThat(open.body().path("edition").asInt()).isEqualTo(abandoned + 1);
		assertThat(open.body().path("over").asInt()).isEqualTo(1);
		assertThat(open.body().path("myPrediction").isNull()).isTrue();
	}

	@Test
	void theOpenWindowCountsLegalBallsUntilTheNextOverLocks() throws Exception {
		Fan fan = fan("Watcher");
		bowl(PredictionIntegrationTest::wide);
		bowl(s -> runs(s, 2));
		Res open = call("GET", "/api/matches/demo/predictions/open", null, fan.token());
		assertThat(open.status()).isEqualTo(200);
		assertThat(open.body().path("edition").asInt()).isEqualTo(edition);
		assertThat(open.body().path("innings").asInt()).isEqualTo(1);
		assertThat(open.body().path("over").asInt()).isEqualTo(2);
		assertThat(open.body().path("ballsUntilLock").asInt()).isEqualTo(5);
		assertThat(open.body().path("available").asBoolean()).isTrue();
		assertThat(open.body().has("myPrediction")).isTrue();
	}

	// ---- leaderboard ----

	@Test
	void theLeaderboardIsCumulativeAcrossEditionsWithCompetitionRanking() throws Exception {
		Fan top = fan("Zara Top");
		Fan tieA = fan("Aman Tie");
		Fan tieB = fan("Bela Tie");
		// Edition A, over 1 makes 3 runs (0-5).
		predict(top, 1, 1, "0-5");
		predict(tieA, 1, 1, "6-10");
		predict(tieB, 1, 1, "6-10");
		over(0, 1, 1, 1, 0, 0, 0);
		writer.abandon(MATCH, state, lastSeq);
		// Edition B, over 1 makes 12 runs (11+).
		predict(top, 1, 1, "11+");
		predict(tieA, 1, 1, "0-5");
		predict(tieB, 1, 1, "0-5");
		over(0, 6, 6, 0, 0, 0, 0);

		Thread.sleep(1100); // past the leaderboard's 1 s read cache
		Res res = call("GET", "/api/matches/demo/leaderboard", null, null);
		assertThat(res.status()).isEqualTo(200);
		List<JsonNode> rows = new ArrayList<>();
		res.body().path("leaderboard").forEach(rows::add);
		assertThat(rows).isNotEmpty().hasSizeLessThanOrEqualTo(LeaderboardService.TOP);

		JsonNode zara = rows.stream().filter(r -> r.path("userId").asLong() == top.id()).findFirst().orElseThrow();
		JsonNode aman = rows.stream().filter(r -> r.path("userId").asLong() == tieA.id()).findFirst().orElseThrow();
		JsonNode bela = rows.stream().filter(r -> r.path("userId").asLong() == tieB.id()).findFirst().orElseThrow();
		assertThat(zara.path("points").asInt()).isEqualTo(20);
		assertThat(zara.path("predictions").asInt()).isEqualTo(2);
		assertThat(zara.path("name").asString()).isEqualTo("Zara Top");
		assertThat(aman.path("points").asInt()).isEqualTo(3);
		assertThat(bela.path("points").asInt()).isEqualTo(3);
		assertThat(aman.path("rank").asInt()).isEqualTo(bela.path("rank").asInt());
		assertThat(rows.indexOf(aman)).as("ties ordered by name").isLessThan(rows.indexOf(bela));

		// Competition ranking over the whole list: ties share a rank, the next rank skips.
		for (int i = 0; i < rows.size(); i++) {
			int expected = i == 0 ? 1
					: rows.get(i).path("points").asInt() == rows.get(i - 1).path("points").asInt()
							? rows.get(i - 1).path("rank").asInt() : i + 1;
			assertThat(rows.get(i).path("rank").asInt()).as("row %d", i).isEqualTo(expected);
			if (i > 0) {
				assertThat(rows.get(i).path("points").asInt()).isLessThanOrEqualTo(rows.get(i - 1).path("points").asInt());
			}
		}
	}

	@Test
	void myPredictionsNeedATokenAndShowTheirOutcome() throws Exception {
		assertError(call("GET", "/api/matches/demo/predictions", null, null), 401, "unauthorized");
		Fan fan = fan("History");
		predict(fan, 1, 1, "0-5");
		over(0, 0, 0, 0, 0, 0, 0);
		Res res = call("GET", "/api/matches/demo/predictions", null, fan.token());
		assertThat(res.status()).isEqualTo(200);
		JsonNode p = res.body().path("predictions").get(0);
		assertThat(p.path("status").asString()).isEqualTo("scored");
		assertThat(p.path("points").asInt()).isEqualTo(10);
		assertThat(p.path("actualRuns").asInt()).isZero();
	}

	private static List<JsonNode> parse(BallWriter.Written w) {
		return w.messages().stream().map(JSON::readTree).toList();
	}

}
