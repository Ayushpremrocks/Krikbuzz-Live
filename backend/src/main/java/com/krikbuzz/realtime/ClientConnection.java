package com.krikbuzz.realtime;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketMessage;
import org.springframework.web.socket.WebSocketSession;

/**
 * One fan's socket: a bounded outbound queue drained by a single writer thread, so a slow
 * client can never block the hub or other fans. If the queue fills, the socket is closed with
 * 1013 and the client reconnects with {@code since}. Fields under "hub state" are only touched
 * on the hub's dispatcher thread.
 */
final class ClientConnection {

	enum Mode {
		BUFFERING, LIVE
	}

	static final CloseStatus TOO_SLOW = new CloseStatus(1013, "client too slow; reconnect with since");

	private static final Logger log = LoggerFactory.getLogger(ClientConnection.class);

	final WebSocketSession session;
	private final BlockingQueue<WebSocketMessage<?>> queue;
	private final Thread writer;
	private volatile boolean closed;

	// ---- hub state (dispatcher thread only) ----
	Mode mode = Mode.BUFFERING;
	long lastSentSeq = -1;
	final List<Envelope> buffer = new ArrayList<>();
	/** Seqs whose stored commentary was already sent during replay. */
	final Set<Long> replayedCommentary = new HashSet<>();

	ClientConnection(WebSocketSession session, int capacity) {
		this.session = session;
		this.queue = new ArrayBlockingQueue<>(capacity);
		this.writer = Thread.ofVirtual().name("ws-writer-" + session.getId()).start(this::drain);
	}

	String id() {
		return session.getId();
	}

	boolean isClosed() {
		return closed;
	}

	/** Queues a message; a full queue means the client cannot keep up, so it is closed. */
	boolean offer(WebSocketMessage<?> message) {
		if (closed) {
			return false;
		}
		if (!queue.offer(message)) {
			log.info("Closing slow client {}: outbound queue full", id());
			close(TOO_SLOW);
			return false;
		}
		return true;
	}

	/** For replay: waits for room (the writer is draining) and only gives up on a stalled client. */
	boolean offerBlocking(WebSocketMessage<?> message, long timeoutMs) {
		if (closed) {
			return false;
		}
		try {
			if (queue.offer(message, timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)) {
				return true;
			}
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			return false;
		}
		log.info("Closing stalled client {} during replay", id());
		close(TOO_SLOW);
		return false;
	}

	private void drain() {
		try {
			while (!closed) {
				WebSocketMessage<?> message = queue.take();
				if (session.isOpen()) {
					session.sendMessage(message);
				}
			}
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
		}
		catch (IOException | RuntimeException ex) {
			log.debug("Send to {} failed: {}", id(), ex.toString());
			close(CloseStatus.SERVER_ERROR);
		}
	}

	void close(CloseStatus status) {
		if (closed) {
			return;
		}
		closed = true;
		writer.interrupt();
		try {
			if (session.isOpen()) {
				session.close(status);
			}
		}
		catch (IOException | RuntimeException ex) {
			log.debug("Close of {} failed: {}", id(), ex.toString());
		}
	}

}
