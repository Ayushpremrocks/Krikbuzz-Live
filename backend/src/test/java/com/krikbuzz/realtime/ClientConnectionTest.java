package com.krikbuzz.realtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.concurrent.CountDownLatch;

import org.junit.jupiter.api.Test;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

class ClientConnectionTest {

	@Test
	void aClientThatStopsReadingIsClosedWith1013WhenItsQueueFills() throws Exception {
		WebSocketSession session = mock(WebSocketSession.class);
		when(session.getId()).thenReturn("slow");
		when(session.isOpen()).thenReturn(true);
		CountDownLatch never = new CountDownLatch(1);
		doAnswer(inv -> {
			never.await(); // the network write never completes
			return null;
		}).when(session).sendMessage(any());

		ClientConnection conn = new ClientConnection(session, 4);
		boolean accepted = true;
		for (int i = 0; i < 10 && accepted; i++) {
			accepted = conn.offer(new TextMessage("{\"type\":\"ball\"}"));
		}

		assertThat(accepted).isFalse();
		assertThat(conn.isClosed()).isTrue();
		verify(session, timeout(1000)).close(ClientConnection.TOO_SLOW);
		assertThat(ClientConnection.TOO_SLOW.getCode()).isEqualTo(1013);
	}

	@Test
	void messagesAreWrittenInOrderByTheSingleWriter() throws Exception {
		WebSocketSession session = mock(WebSocketSession.class);
		when(session.getId()).thenReturn("fast");
		when(session.isOpen()).thenReturn(true);
		java.util.List<String> written = new java.util.concurrent.CopyOnWriteArrayList<>();
		CountDownLatch done = new CountDownLatch(50);
		doAnswer(inv -> {
			written.add(((TextMessage) inv.getArgument(0)).getPayload());
			done.countDown();
			return null;
		}).when(session).sendMessage(any());

		ClientConnection conn = new ClientConnection(session, 256);
		for (int i = 0; i < 50; i++) {
			assertThat(conn.offer(new TextMessage(Integer.toString(i)))).isTrue();
		}

		assertThat(done.await(5, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
		assertThat(written).containsExactlyElementsOf(java.util.stream.IntStream.range(0, 50).mapToObj(Integer::toString).toList());
		conn.close(org.springframework.web.socket.CloseStatus.NORMAL);
	}

	@Test
	void timestampIsAppendedToTheStoredJson() {
		assertThat(Envelope.withTs("{\"type\":\"ball\",\"seq\":5}", 123)).isEqualTo("{\"type\":\"ball\",\"seq\":5,\"ts\":123}");
		assertThat(Envelope.withTs("{}", 9)).isEqualTo("{\"ts\":9}");
	}

}
