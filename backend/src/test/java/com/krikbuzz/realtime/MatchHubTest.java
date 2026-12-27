package com.krikbuzz.realtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import com.krikbuzz.common.KrikbuzzProperties;
import com.krikbuzz.match.MatchRepository;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class MatchHubTest {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private final MatchRepository repo = mock(MatchRepository.class);
	private final List<JsonNode> sent = new CopyOnWriteArrayList<>();
	private MatchHub hub;

	private static String ball(long seq) {
		return "{\"type\":\"ball\",\"seq\":" + seq + ",\"edition\":1}";
	}

	private static String commentary(long ballSeq, String text) {
		return "{\"type\":\"commentary\",\"ballSeq\":" + ballSeq + ",\"text\":\"" + text + "\",\"source\":\"template\"}";
	}

	@BeforeEach
	void startHub() throws Exception {
		when(repo.match("demo")).thenReturn(Optional.of(new MatchRepository.MatchRow("demo", "Demo", 1, 0, false)));
		when(repo.lastSeq("demo")).thenReturn(0L);
		hub = new MatchHub(repo, JSON, Clock.systemUTC(), new KrikbuzzProperties("test"));
		hub.start();

		WebSocketSession session = mock(WebSocketSession.class);
		when(session.getId()).thenReturn("fan");
		when(session.isOpen()).thenReturn(true);
		doAnswer(inv -> {
			if (inv.getArgument(0) instanceof TextMessage t) {
				sent.add(JSON.readTree(t.getPayload()));
			}
			return null;
		}).when(session).sendMessage(any());
		hub.register(session, null);
		waitFor(() -> sent.size() >= 2); // hello, caught_up
	}

	private static void waitFor(BooleanSupplier condition) throws InterruptedException {
		long deadline = System.nanoTime() + 2_000_000_000L;
		while (!condition.getAsBoolean()) {
			assertThat(System.nanoTime()).as("timed out waiting").isLessThan(deadline);
			Thread.sleep(10);
		}
	}

	@AfterEach
	void stopHub() {
		hub.stop();
	}

	private List<String> received() {
		return sent.stream().skip(2).map(m -> m.path("type").asString() + ":" + m.path("seq").asLong(m.path("ballSeq").asLong()))
			.toList();
	}

	@Test
	void aGapIsFilledFromTheDatabaseAndItsCommentaryIsNotSentAgainWhenRedisDeliversIt() throws Exception {
		// Ball 1's Redis message is lost (or the 1 s poll got there first): the DB already has its line.
		when(repo.ballsBetween("demo", 0, 1))
			.thenReturn(List.of(new MatchRepository.StoredBall(1, ball(1), "Tight start.", "template")));

		hub.onPublished(ball(2));
		hub.onPublished(commentary(1, "Tight start."));
		hub.onPublished(commentary(2, "Driven."));
		hub.onPublished(ball(2));

		waitFor(() -> received().size() >= 4);
		Thread.sleep(200);
		assertThat(received()).containsExactly("ball:1", "commentary:1", "ball:2", "commentary:2");
		assertThat(sent).allSatisfy(m -> assertThat(m.path("ts").isIntegralNumber()).isTrue());
	}

}
