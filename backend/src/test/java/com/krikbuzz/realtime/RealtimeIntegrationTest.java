package com.krikbuzz.realtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.krikbuzz.match.BallWriter;
import com.krikbuzz.match.MatchEngine;
import com.krikbuzz.match.MatchRepository;
import com.krikbuzz.match.MatchState;
import com.krikbuzz.match.Simulator;
import com.krikbuzz.match.SimulatorLease;
import com.krikbuzz.support.AppCluster;
import com.krikbuzz.support.WsTestClient;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * End-to-end realtime guarantees over real sockets, real PostgreSQL and real Redis, with one or
 * two application instances: order, replay without gaps or duplicates, cross-instance fan-out,
 * lease failover, fencing, admin restart and retention.
 */
class RealtimeIntegrationTest {

	private static final JsonMapper JSON = JsonMapper.builder().build();
	private static final Duration WAIT = Duration.ofSeconds(30);
	private final HttpClient http = HttpClient.newHttpClient();

	private JsonNode getJson(String url) throws Exception {
		return JSON.readTree(http.send(HttpRequest.newBuilder(URI.create(url)).build(), HttpResponse.BodyHandlers.ofString()).body());
	}

	private int status(String url) throws Exception {
		return http.send(HttpRequest.newBuilder(URI.create(url)).build(), HttpResponse.BodyHandlers.discarding()).statusCode();
	}

	private long lastSeq(AppCluster.Instance app) throws Exception {
		return getJson(app.http("/api/matches")).path("matches").get(0).path("lastSeq").asLong();
	}

	private void awaitSeq(AppCluster.Instance app, long atLeast) throws Exception {
		long deadline = System.currentTimeMillis() + WAIT.toMillis();
		while (lastSeq(app) < atLeast) {
			assertThat(System.currentTimeMillis()).as("waiting for seq %d", atLeast).isLessThan(deadline);
			Thread.sleep(50);
		}
	}

	private static List<Long> ballSeqs(List<JsonNode> messages) {
		return messages.stream().filter(m -> "ball".equals(m.path("type").asString())).map(m -> m.path("seq").asLong()).toList();
	}

	private static void assertContiguous(List<Long> seqs, long first) {
		assertThat(seqs).isNotEmpty();
		for (int i = 0; i < seqs.size(); i++) {
			assertThat(seqs.get(i)).as("ball #%d: no gap, duplicate or reordering", i).isEqualTo(first + i);
		}
	}

	@Test
	void liveBallsArriveInOrderWithServerTimestampsAndMatchTheRestApi() throws Exception {
		try (AppCluster cluster = new AppCluster()) {
			AppCluster.Instance app = cluster.start("app1", true);
			try (WsTestClient ws = WsTestClient.connect(app.ws("?matchId=demo"))) {
				assertThat(ws.next(WAIT).path("type").asString()).isEqualTo("hello");
				assertThat(ws.next(WAIT).path("type").asString()).isEqualTo("caught_up");

				List<JsonNode> messages = ws.untilBalls(25, WAIT);
				List<Long> seqs = ballSeqs(messages);
				assertContiguous(seqs, seqs.get(0));

				for (JsonNode m : messages) {
					assertThat(m.path("ts").isIntegralNumber()).as("every message has ts").isTrue();
					boolean ball = "ball".equals(m.path("type").asString());
					assertThat(m.has("seq")).as("only ball carries seq: %s", m).isEqualTo(ball);
				}
				// At most one commentary line per ball, always for a ball we have seen or will see.
				List<Long> commentary = messages.stream().filter(m -> "commentary".equals(m.path("type").asString()))
					.map(m -> m.path("ballSeq").asLong()).toList();
				assertThat(new HashSet<>(commentary)).hasSameSizeAs(commentary);

				JsonNode rest = getJson(app.http("/api/matches/demo/balls?since=" + (seqs.get(0) - 1)));
				JsonNode firstWs = messages.stream().filter(m -> m.path("seq").asLong() == seqs.get(0)).findFirst().orElseThrow();
				JsonNode firstRest = rest.path("balls").get(0);
				assertThat(firstRest.path("seq").asLong()).isEqualTo(seqs.get(0));
				for (String field : List.of("edition", "innings", "over", "ballInOver", "overs", "batter", "bowler",
						"runsBat", "totalRuns", "isLegal", "score", "createdAt")) {
					assertThat(firstRest.path(field)).as(field).isEqualTo(firstWs.path(field));
				}
				assertThat(firstRest.has("commentary")).isTrue();
				assertThat(firstRest.has("commentarySource")).isTrue();
				if (!firstRest.path("commentary").isNull()) {
					assertThat(firstRest.path("commentarySource").asString()).isIn("template", "gemini", "groq");
				}
			}

			JsonNode list = getJson(app.http("/api/matches"));
			assertThat(list.path("matches").get(0).path("id").asString()).isEqualTo("demo");
			assertThat(list.path("matches").get(0).path("teams").path("home").asString()).isNotBlank();
			JsonNode detail = getJson(app.http("/api/matches/demo"));
			assertThat(detail.path("scorecard").path("innings").get(0).path("batting").isArray()).isTrue();
			assertThat(status(app.http("/api/matches/demo/balls?since=-1"))).isEqualTo(400);
			assertThat(status(app.http("/api/matches/demo/balls?since=abc"))).isEqualTo(400);
			assertThat(status(app.http("/api/matches/nope/balls"))).isEqualTo(404);
			assertThat(status(app.http("/api/matches/nope"))).isEqualTo(404);
		}
	}

	@Test
	void replayFromSinceHandsOverToLiveWithNoGapsOrDuplicates() throws Exception {
		try (AppCluster cluster = new AppCluster()) {
			AppCluster.Instance app = cluster.start("app1", true);
			awaitSeq(app, 40);

			// Many clients at once, each with a different since, while balls keep arriving.
			Random random = new Random(7);
			List<CompletableFuture<Void>> clients = new ArrayList<>();
			try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
				for (int i = 0; i < 12; i++) {
					long since = Math.max(0, lastSeq(app) - random.nextInt(35));
					clients.add(CompletableFuture.runAsync(() -> {
						try (WsTestClient ws = WsTestClient.connect(app.ws("?matchId=demo&since=" + since))) {
							JsonNode hello = ws.next(WAIT);
							assertThat(hello.path("type").asString()).isEqualTo("hello");
							List<JsonNode> messages = ws.untilBalls((int) (hello.path("latestSeq").asLong() - since) + 10, WAIT);
							assertContiguous(ballSeqs(messages), since + 1);
							long caughtUp = messages.stream().filter(m -> "caught_up".equals(m.path("type").asString()))
								.findFirst().orElseThrow().path("lastSeq").asLong();
							assertThat(caughtUp).isGreaterThanOrEqualTo(hello.path("latestSeq").asLong());
						}
						catch (Exception ex) {
							throw new RuntimeException(ex);
						}
					}, pool));
				}
				CompletableFuture.allOf(clients.toArray(CompletableFuture[]::new)).join();
			}
		}
	}

	@Test
	void twoInstancesFanOutTheSameStreamAndReplayWorksAcrossInstances() throws Exception {
		try (AppCluster cluster = new AppCluster()) {
			AppCluster.Instance app1 = cluster.start("app1", true);
			AppCluster.Instance app2 = cluster.start("app2", true);
			awaitSeq(app1, 5);

			try (WsTestClient on1 = WsTestClient.connect(app1.ws("?matchId=demo"));
					WsTestClient on2 = WsTestClient.connect(app2.ws("?matchId=demo"))) {
				assertThat(on1.next(WAIT).path("instance").asString()).isEqualTo("app1");
				assertThat(on2.next(WAIT).path("instance").asString()).isEqualTo("app2");
				List<Long> from1 = ballSeqs(on1.untilBalls(20, WAIT));
				List<Long> from2 = ballSeqs(on2.untilBalls(20, WAIT));
				assertContiguous(from1, from1.get(0));
				assertContiguous(from2, from2.get(0));
				Set<Long> overlap = new HashSet<>(from1);
				overlap.retainAll(from2);
				assertThat(overlap).as("both instances deliver the same balls").hasSizeGreaterThan(15);

				// A fan who was on app1 reconnects to app2 with the last seq they saw.
				long since = from1.get(from1.size() - 1);
				try (WsTestClient moved = WsTestClient.connect(app2.ws("?matchId=demo&since=" + since))) {
					assertContiguous(ballSeqs(moved.untilBalls(10, WAIT)), since + 1);
				}
			}
		}
	}

	@Test
	void stoppingTheLeaseHolderHandsOverWithoutLosingOrRepeatingBalls() throws Exception {
		try (AppCluster cluster = new AppCluster()) {
			AppCluster.Instance app1 = cluster.start("app1", true);
			AppCluster.Instance app2 = cluster.start("app2", true);
			awaitSeq(app1, 5);
			String holderId = app1.bean(SimulatorLease.class).holder("demo");
			AppCluster.Instance holder = "app1".equals(holderId) ? app1 : app2;
			AppCluster.Instance standby = holder == app1 ? app2 : app1;

			try (WsTestClient ws = WsTestClient.connect(standby.ws("?matchId=demo"))) {
				ws.nextOfType("caught_up", WAIT);
				List<JsonNode> before = ws.untilBalls(10, WAIT);
				cluster.stop(holder);
				List<JsonNode> after = ws.untilBalls(20, WAIT);

				List<JsonNode> all = new ArrayList<>(before);
				all.addAll(after);
				List<Long> seqs = ballSeqs(all);
				assertContiguous(seqs, seqs.get(0));
				assertThat(standby.bean(SimulatorLease.class).holder("demo")).isEqualTo(standby.id());

				// Cadence holds across the handover (graceful stop releases the lease at once).
				List<Long> times = all.stream().filter(m -> "ball".equals(m.path("type").asString()))
					.map(m -> m.path("createdAt").asLong()).toList();
				long maxGap = 0;
				for (int i = 1; i < times.size(); i++) {
					maxGap = Math.max(maxGap, times.get(i) - times.get(i - 1));
				}
				assertThat(maxGap).isLessThan(AppCluster.BALL_INTERVAL_MS + AppCluster.LEASE_RETRY_MS + 400);
			}
		}
	}

	@Test
	void aCrashedLeaseHolderIsReplacedWithinOneBallIntervalPlusGrace() throws Exception {
		try (AppCluster cluster = new AppCluster()) {
			AppCluster.Instance app1 = cluster.start("app1", true);
			AppCluster.Instance app2 = cluster.start("app2", true);
			awaitSeq(app1, 5);
			SimulatorLease lease = app1.bean(SimulatorLease.class);
			AppCluster.Instance holder = "app1".equals(lease.holder("demo")) ? app1 : app2;
			AppCluster.Instance standby = holder == app1 ? app2 : app1;

			try (WsTestClient ws = WsTestClient.connect(standby.ws("?matchId=demo"))) {
				ws.nextOfType("caught_up", WAIT);
				List<JsonNode> all = new ArrayList<>(ws.untilBalls(10, WAIT));
				// Die right after a ball, keeping the lease: the worst case, nobody releases anything.
				holder.bean(Simulator.class).haltWithoutRelease();
				assertThat(lease.holder("demo")).as("a crash leaves the lease behind").isEqualTo(holder.id());
				all.addAll(ws.untilBalls(20, WAIT));

				List<Long> seqs = ballSeqs(all);
				assertContiguous(seqs, seqs.get(0));
				assertThat(lease.holder("demo")).isEqualTo(standby.id());
				List<Long> times = all.stream().filter(m -> "ball".equals(m.path("type").asString()))
					.map(m -> m.path("createdAt").asLong()).toList();
				long maxGap = 0;
				for (int i = 1; i < times.size(); i++) {
					maxGap = Math.max(maxGap, times.get(i) - times.get(i - 1));
				}
				// The lease expires at due + grace, so the takeover costs grace + retry + resume time,
				// not a whole lease lifetime. Production: 2500 + 150 + 50 + resume < 3000.
				assertThat(maxGap).isLessThan(AppCluster.BALL_INTERVAL_MS + AppCluster.LEASE_GRACE_MS
						+ AppCluster.LEASE_RETRY_MS + 250);
			}
		}
	}

	@Test
	void aStaleWriterIsFencedOutByTheDatabase() throws Exception {
		try (AppCluster cluster = new AppCluster()) {
			AppCluster.Instance app = cluster.start("app1", false);
			MatchRepository repo = app.bean(MatchRepository.class);
			BallWriter writer = app.bean(BallWriter.class);
			Random rng = new Random(1);

			MatchState state = new MatchState(MatchEngine.newEdition(1, rng));
			writer.write("demo", 0, state, MatchEngine.next(state, rng), true, 3);
			assertThat(repo.lastSeq("demo")).isEqualTo(1);

			// A second simulator that still believes last_seq is 0 must not write.
			MatchState stale = new MatchState(state.setup());
			assertThatThrownBy(() -> writer.write("demo", 0, stale, MatchEngine.next(stale, rng), false, 3))
				.isInstanceOf(BallWriter.StaleWriterException.class);
			assertThat(repo.lastSeq("demo")).isEqualTo(1);
			assertThat(app.bean(JdbcClient.class).sql("SELECT count(*) FROM balls").query(Long.class).single()).isEqualTo(1);
		}
	}

	@Test
	void adminRestartStartsANewEditionWithoutResettingSeqAndOnlyThreeEditionsAreKept() throws Exception {
		try (AppCluster cluster = new AppCluster()) {
			AppCluster.Instance app = cluster.start("app1", true);
			String token = JSON.readTree(http.send(HttpRequest.newBuilder(URI.create(app.http("/api/auth/login")))
				.header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString("{\"email\":\"admin@test.krikbuzz\",\"password\":\"test-admin-password\"}"))
				.build(), HttpResponse.BodyHandlers.ofString()).body()).path("token").asString();

			try (WsTestClient ws = WsTestClient.connect(app.ws("?matchId=demo&since=0"))) {
				List<JsonNode> all = new ArrayList<>();
				for (int restart = 0; restart < 4; restart++) {
					all.addAll(ws.untilBalls(3, WAIT));
					HttpResponse<String> res = http.send(HttpRequest.newBuilder(URI.create(app.http("/api/matches/demo/simulate")))
						.header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
						.POST(HttpRequest.BodyPublishers.ofString("{\"action\":\"restart\"}")).build(), HttpResponse.BodyHandlers.ofString());
					assertThat(res.statusCode()).isEqualTo(200);
					assertThat(JSON.readTree(res.body()).path("leaseHolder").asString()).isEqualTo("app1");
					JsonNode result;
					do {
						result = ws.nextOfType("match_event", WAIT);
						all.add(result);
					}
					while (!"result".equals(result.path("kind").asString()));
					assertThat(result.path("result").asString()).isEqualTo("Match abandoned");
					assertThat(result.has("seq")).isFalse();
				}
				all.addAll(ws.untilBalls(3, WAIT));

				List<Long> seqs = ballSeqs(all);
				assertContiguous(seqs, 1);
				List<Integer> editions = all.stream().filter(m -> "ball".equals(m.path("type").asString()))
					.map(m -> m.path("edition").asInt()).distinct().toList();
				assertThat(editions).containsExactly(1, 2, 3, 4, 5);
			}
			List<Integer> kept = app.bean(JdbcClient.class).sql("SELECT DISTINCT edition FROM balls ORDER BY edition")
				.query(Integer.class).list();
			assertThat(kept).containsExactly(3, 4, 5);
		}
	}

}
