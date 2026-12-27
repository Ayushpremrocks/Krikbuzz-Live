package com.krikbuzz.support;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A raw WebSocket client for tests, built on the JDK client: no STOMP, no SockJS, the
 * same way the graders connect. Collects every text frame as parsed JSON.
 */
public final class WsTestClient implements AutoCloseable {

	/** Close code and reason the server sent. */
	public record Closed(int code, String reason) {
	}

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private final BlockingQueue<JsonNode> messages = new LinkedBlockingQueue<>();
	private final CompletableFuture<Closed> closed = new CompletableFuture<>();
	private final WebSocket socket;

	private WsTestClient(URI uri) {
		this.socket = HttpClient.newHttpClient()
			.newWebSocketBuilder()
			.connectTimeout(Duration.ofSeconds(5))
			.buildAsync(uri, new Listener())
			.join();
	}

	public static WsTestClient connect(String url) {
		return new WsTestClient(URI.create(url));
	}

	/** Next message, or fails the test if none arrives in time. */
	public JsonNode next(Duration timeout) throws InterruptedException {
		JsonNode node = messages.poll(timeout.toMillis(), TimeUnit.MILLISECONDS);
		if (node == null) {
			throw new AssertionError("No WebSocket message within " + timeout);
		}
		return node;
	}

	/** Skips messages until one of {@code type} arrives. */
	public JsonNode nextOfType(String type, Duration timeout) throws InterruptedException {
		long deadline = System.nanoTime() + timeout.toNanos();
		while (true) {
			long left = deadline - System.nanoTime();
			JsonNode node = messages.poll(Math.max(0, left), TimeUnit.NANOSECONDS);
			if (node == null) {
				throw new AssertionError("No '" + type + "' message within " + timeout);
			}
			if (type.equals(node.path("type").asString())) {
				return node;
			}
		}
	}

	/** Every message received until {@code count} ball messages have arrived. */
	public java.util.List<JsonNode> untilBalls(int count, Duration timeout) throws InterruptedException {
		java.util.List<JsonNode> all = new java.util.ArrayList<>();
		long deadline = System.nanoTime() + timeout.toNanos();
		int balls = 0;
		while (balls < count) {
			long left = deadline - System.nanoTime();
			JsonNode node = messages.poll(Math.max(0, left), TimeUnit.NANOSECONDS);
			if (node == null) {
				throw new AssertionError("Only " + balls + " of " + count + " balls within " + timeout);
			}
			all.add(node);
			if ("ball".equals(node.path("type").asString())) {
				balls++;
			}
		}
		return all;
	}

	public void sendJson(String json) {
		socket.sendText(json, true).join();
	}

	/** Waits for the server to close the connection. */
	public Closed awaitClose(Duration timeout) throws Exception {
		return closed.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
	}

	@Override
	public void close() {
		if (!socket.isOutputClosed()) {
			socket.sendClose(WebSocket.NORMAL_CLOSURE, "bye");
		}
		socket.abort();
	}

	private final class Listener implements WebSocket.Listener {

		private final StringBuilder partial = new StringBuilder();

		@Override
		public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
			partial.append(data);
			if (last) {
				messages.add(JSON.readTree(partial.toString()));
				partial.setLength(0);
			}
			webSocket.request(1);
			return null;
		}

		@Override
		public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
			closed.complete(new Closed(statusCode, reason));
			return null;
		}

		@Override
		public void onError(WebSocket webSocket, Throwable error) {
			closed.completeExceptionally(error);
		}

	}

}
