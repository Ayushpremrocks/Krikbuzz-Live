package com.krikbuzz.realtime;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.MultiValueMap;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;
import org.springframework.web.util.UriComponentsBuilder;

import com.krikbuzz.common.KrikbuzzProperties;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Plain WebSocket endpoint at {@code /ws?matchId=<id>&since=<seq>} (no STOMP, no SockJS).
 *
 * <p>Phase 1 scope: validate the query, send {@code hello}, answer {@code ping} with
 * {@code pong}. Phase 3 adds the match hub: replay from {@code since}, live fan-out,
 * per-connection bounded queues and heartbeats. The connection rules here stay the same.
 */
@Component
public class MatchWebSocketHandler extends TextWebSocketHandler {

	static final CloseStatus BAD_REQUEST = new CloseStatus(4400, "matchId is required and since must be a non-negative integer");
	static final CloseStatus UNKNOWN_MATCH = new CloseStatus(4404, "unknown match");

	private static final Logger log = LoggerFactory.getLogger(MatchWebSocketHandler.class);
	private static final Set<String> KNOWN_MATCHES = Set.of("demo");
	/**
	 * Some proxies (Render's edge) drop a close frame sent while the upgrade is still being set
	 * up. Rejections therefore send an {@code error} message first, then close shortly after,
	 * off the handshake thread.
	 */
	static final Duration REJECT_CLOSE_DELAY = Duration.ofMillis(200);

	private final JsonMapper json;
	private final Clock clock;
	private final String instanceId;

	public MatchWebSocketHandler(JsonMapper json, Clock clock, KrikbuzzProperties props) {
		this.json = json;
		this.clock = clock;
		this.instanceId = props.instanceId();
	}

	@Override
	public void afterConnectionEstablished(WebSocketSession session) throws IOException {
		MultiValueMap<String, String> query = UriComponentsBuilder.fromUri(session.getUri()).build().getQueryParams();
		String matchId = query.getFirst("matchId");
		String since = query.getFirst("since");

		if (matchId == null || matchId.isBlank() || (since != null && parseSince(since) < 0)) {
			reject(session, BAD_REQUEST, "bad_request");
			return;
		}
		if (!KNOWN_MATCHES.contains(matchId)) {
			reject(session, UNKNOWN_MATCH, "not_found");
			return;
		}

		Map<String, Object> hello = new LinkedHashMap<>();
		hello.put("type", "hello");
		hello.put("matchId", matchId);
		hello.put("edition", 0);
		hello.put("latestSeq", 0);
		hello.put("instance", instanceId);
		send(session, hello);
	}

	@Override
	protected void handleTextMessage(WebSocketSession session, TextMessage message) throws IOException {
		JsonNode node;
		try {
			node = json.readTree(message.getPayload());
		} catch (RuntimeException ex) {
			return; // Client messages are untrusted; ignore anything that is not JSON.
		}
		if ("ping".equals(node.path("type").asString(null))) {
			send(session, new LinkedHashMap<>(Map.of("type", "pong")));
		}
	}

	@Override
	public void handleTransportError(WebSocketSession session, Throwable exception) {
		log.debug("WebSocket transport error on {}: {}", session.getId(), exception.toString());
	}

	/** Tells the client why in an {@code error} message, then closes with the matching code. */
	private void reject(WebSocketSession session, CloseStatus status, String error) throws IOException {
		Map<String, Object> message = new LinkedHashMap<>();
		message.put("type", "error");
		message.put("code", status.getCode());
		message.put("error", error);
		message.put("message", status.getReason());
		send(session, message);
		Thread.ofVirtual().name("ws-reject-" + session.getId()).start(() -> {
			try {
				Thread.sleep(REJECT_CLOSE_DELAY);
				session.close(status);
			} catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
			} catch (IOException | RuntimeException ex) {
				log.debug("Could not close rejected socket {}: {}", session.getId(), ex.toString());
			}
		});
	}

	/** Adds the server timestamp every message carries, then sends. */
	private void send(WebSocketSession session, Map<String, Object> message) throws IOException {
		message.put("ts", clock.millis());
		synchronized (session) {
			if (session.isOpen()) {
				session.sendMessage(new TextMessage(json.writeValueAsString(message)));
			}
		}
	}

	/** Returns the parsed value, or -1 if it is not a non-negative integer. */
	static long parseSince(String raw) {
		try {
			long value = Long.parseLong(raw);
			return value >= 0 ? value : -1;
		} catch (NumberFormatException ex) {
			return -1;
		}
	}

}
