package com.krikbuzz.realtime;

import java.time.Clock;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.PingMessage;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;

import com.krikbuzz.common.KrikbuzzProperties;
import com.krikbuzz.match.MatchRepository;
import com.krikbuzz.match.Simulator;

import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Fans out the demo match to this instance's sockets. All ordering decisions run on one
 * dispatcher thread, so live delivery and the replay hand-off can never interleave:
 * <ul>
 * <li>Redis messages arrive in publish order; a ball whose seq jumps ahead is preceded by the
 * missing balls read from the DB, and duplicates are dropped.</li>
 * <li>Every second the hub compares its last seq with {@code matches.last_seq}, which repairs a
 * lost final message.</li>
 * <li>Replay: register as BUFFERING, send DB balls after {@code since} from another thread, then
 * {@code goLive} on the dispatcher flushes the buffer, skipping anything already sent.</li>
 * </ul>
 */
@Component
public class MatchHub implements SmartLifecycle {

	static final String MATCH = Simulator.MATCH;
	static final CloseStatus RESTARTING = new CloseStatus(1012, "server restarting; reconnect with since");
	private static final int QUEUE_CAPACITY = 256;
	private static final int MAX_BUFFER = 2000;
	private static final int COMMENTARY_MEMORY = 512;
	private static final long REPLAY_STALL_MS = 5000;

	private static final Logger log = LoggerFactory.getLogger(MatchHub.class);

	private final MatchRepository repo;
	private final JsonMapper json;
	private final Clock clock;
	private final String instanceId;
	private final AtomicInteger connected = new AtomicInteger();

	private ExecutorService dispatcher;
	private ScheduledExecutorService ticker;
	private volatile boolean running;

	// ---- dispatcher state ----
	private long lastSeq;
	private int edition;
	private final Map<String, ClientConnection> connections = new LinkedHashMap<>();
	/**
	 * Balls whose commentary was already dispatched. A gap fill sends a ball's stored line, and the
	 * same line can then arrive from Redis; every ball gets exactly one. Bounded: oldest evicted.
	 */
	private final Set<Long> commentated = Collections.newSetFromMap(new LinkedHashMap<>(256, 0.75f, false) {
		@Override
		protected boolean removeEldestEntry(Map.Entry<Long, Boolean> eldest) {
			return size() > COMMENTARY_MEMORY;
		}
	});

	public MatchHub(MatchRepository repo, JsonMapper json, Clock clock, KrikbuzzProperties props) {
		this.repo = repo;
		this.json = json;
		this.clock = clock;
		this.instanceId = props.instanceId();
	}

	/** Fans currently connected to this instance (commentary only calls the LLM when > 0). */
	public int connectedCount() {
		return connected.get();
	}

	// ---- inputs ----

	/** A message from the Redis channel. */
	public void onPublished(String message) {
		if (!running) {
			return;
		}
		Envelope env = Envelope.parse(json, message);
		dispatcher.execute(() -> handle(env));
	}

	/** A new socket for the demo match. {@code since} is null when the client did not send it. */
	void register(WebSocketSession session, Long since) {
		ClientConnection conn = new ClientConnection(session, QUEUE_CAPACITY);
		connected.incrementAndGet();
		dispatcher.execute(() -> {
			connections.put(conn.id(), conn);
			conn.offer(text(message("hello").put("matchId", MATCH).put("edition", edition).put("latestSeq", lastSeq)
				.put("instance", instanceId)));
			if (since == null) {
				conn.lastSentSeq = lastSeq;
				conn.mode = ClientConnection.Mode.LIVE;
				conn.offer(text(message("caught_up").put("lastSeq", lastSeq)));
			}
			else {
				conn.mode = ClientConnection.Mode.BUFFERING;
				Thread.ofVirtual().name("ws-replay-" + conn.id()).start(() -> replay(conn, since));
			}
		});
	}

	void unregister(WebSocketSession session) {
		dispatcher.execute(() -> {
			ClientConnection conn = connections.remove(session.getId());
			if (conn != null) {
				connected.decrementAndGet();
				conn.close(CloseStatus.NORMAL);
			}
		});
	}

	void pong(WebSocketSession session) {
		dispatcher.execute(() -> {
			ClientConnection conn = connections.get(session.getId());
			if (conn != null) {
				conn.offer(text(message("pong")));
			}
		});
	}

	// ---- dispatcher-thread logic ----

	private void handle(Envelope env) {
		if ("commentary".equals(env.type())) {
			deliverCommentary(env);
			return;
		}
		if (!env.isBall()) {
			deliver(env);
			return;
		}
		if (env.seq() <= lastSeq) {
			return; // duplicate or already filled from the DB
		}
		if (env.seq() > lastSeq + 1) {
			fill(lastSeq, env.seq() - 1);
		}
		deliverBall(env);
	}

	/** Reads balls in (from, to] from the DB and delivers them in order. */
	private void fill(long from, long to) {
		List<MatchRepository.StoredBall> missing = repo.ballsBetween(MATCH, from, to);
		if (!missing.isEmpty()) {
			log.info("Filling seq gap {}..{} from the database ({} balls)", from + 1, to, missing.size());
		}
		for (MatchRepository.StoredBall b : missing) {
			deliverBall(Envelope.parse(json, b.payload()));
			if (b.commentary() != null) {
				deliverCommentary(Envelope.parse(json, commentaryJson(b)));
			}
		}
	}

	private void deliverCommentary(Envelope env) {
		if (commentated.add(env.ballSeq())) {
			deliver(env);
		}
	}

	private void deliverBall(Envelope ball) {
		deliver(ball);
		lastSeq = ball.seq();
		edition = ball.edition();
	}

	private void deliver(Envelope env) {
		TextMessage wire = new TextMessage(Envelope.withTs(env.json(), clock.millis()));
		for (ClientConnection conn : connections.values()) {
			if (conn.isClosed()) {
				continue;
			}
			if (conn.mode == ClientConnection.Mode.BUFFERING) {
				if (conn.buffer.size() >= MAX_BUFFER) {
					conn.close(ClientConnection.TOO_SLOW);
				}
				else {
					conn.buffer.add(env);
				}
				continue;
			}
			sendLive(conn, env, wire);
		}
	}

	private void sendLive(ClientConnection conn, Envelope env, TextMessage wire) {
		if (env.isBall()) {
			if (env.seq() <= conn.lastSentSeq) {
				return; // already sent (replay overlap)
			}
			conn.lastSentSeq = env.seq();
		}
		conn.offer(wire);
	}

	/** Runs on a replay thread: sends retained balls after {@code since}, then hands back. */
	private void replay(ClientConnection conn, long since) {
		long last = -1;
		try {
			for (MatchRepository.StoredBall b : repo.ballsAfter(MATCH, since)) {
				if (!conn.offerBlocking(new TextMessage(Envelope.withTs(b.payload(), clock.millis())), REPLAY_STALL_MS)) {
					return;
				}
				if (b.commentary() != null) {
					conn.offerBlocking(new TextMessage(Envelope.withTs(commentaryJson(b), clock.millis())), REPLAY_STALL_MS);
					synchronized (conn.replayedCommentary) {
						conn.replayedCommentary.add(b.seq());
					}
				}
				last = b.seq();
			}
		}
		catch (RuntimeException ex) {
			log.warn("Replay for {} failed: {}", conn.id(), ex.toString());
			conn.close(CloseStatus.SERVER_ERROR);
			return;
		}
		long replayedTo = last;
		dispatcher.execute(() -> goLive(conn, replayedTo, since));
	}

	/** On the dispatcher: everything newer than what replay sent is in the buffer. */
	private void goLive(ClientConnection conn, long replayedTo, long since) {
		if (conn.isClosed() || !connections.containsKey(conn.id())) {
			return;
		}
		long sent = replayedTo >= 0 ? replayedTo : Math.min(since, lastSeq);
		conn.lastSentSeq = sent;
		conn.offer(text(message("caught_up").put("lastSeq", sent)));
		conn.mode = ClientConnection.Mode.LIVE;
		for (Envelope env : conn.buffer) {
			if ("commentary".equals(env.type())) {
				boolean alreadySent;
				synchronized (conn.replayedCommentary) {
					alreadySent = conn.replayedCommentary.contains(env.ballSeq());
				}
				if (alreadySent) {
					continue;
				}
			}
			sendLive(conn, env, new TextMessage(Envelope.withTs(env.json(), clock.millis())));
		}
		conn.buffer.clear();
		conn.replayedCommentary.clear();
	}

	private void poll() {
		try {
			long dbLast = repo.lastSeq(MATCH);
			if (dbLast > lastSeq) {
				fill(lastSeq, dbLast);
			}
		}
		catch (RuntimeException ex) {
			log.debug("last_seq poll failed: {}", ex.toString());
		}
	}

	private void heartbeat() {
		TextMessage beat = text(message("heartbeat").put("lastSeq", lastSeq));
		for (ClientConnection conn : connections.values()) {
			if (conn.mode == ClientConnection.Mode.LIVE) {
				conn.offer(beat);
				conn.offer(new PingMessage());
			}
		}
	}

	// ---- helpers ----

	private ObjectNode message(String type) {
		return json.createObjectNode().put("type", type);
	}

	private TextMessage text(ObjectNode node) {
		node.put("ts", clock.millis());
		return new TextMessage(json.writeValueAsString(node));
	}

	private String commentaryJson(MatchRepository.StoredBall b) {
		return json.writeValueAsString(json.createObjectNode().put("type", "commentary").put("ballSeq", b.seq())
			.put("text", b.commentary()).put("source", b.commentarySource()));
	}

	// ---- lifecycle ----

	@Override
	public void start() {
		MatchRepository.MatchRow row = repo.match(MATCH).orElseThrow();
		lastSeq = row.lastSeq();
		edition = row.currentEdition();
		dispatcher = Executors.newSingleThreadExecutor(Thread.ofVirtual().name("hub-dispatcher").factory());
		ticker = Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().name("hub-ticker").factory());
		ticker.scheduleAtFixedRate(() -> dispatcher.execute(this::poll), 1, 1, TimeUnit.SECONDS);
		ticker.scheduleAtFixedRate(() -> dispatcher.execute(this::heartbeat), 15, 15, TimeUnit.SECONDS);
		running = true;
	}

	/**
	 * Tells every fan the server is restarting (the error message survives proxies that drop
	 * close frames), then closes with 1012 so clients reconnect with {@code since} elsewhere.
	 */
	@Override
	public void stop() {
		running = false;
		ticker.shutdownNow();
		dispatcher.execute(() -> {
			for (ClientConnection conn : connections.values()) {
				conn.offer(text(message("error").put("code", RESTARTING.getCode()).put("error", "restarting")
					.put("message", RESTARTING.getReason())));
			}
		});
		dispatcher.shutdown();
		try {
			dispatcher.awaitTermination(2, TimeUnit.SECONDS);
			Thread.sleep(200);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
		}
		connections.values().forEach(c -> c.close(RESTARTING));
	}

	@Override
	public boolean isRunning() {
		return running;
	}

	/** Stops after the drain and the simulator. */
	@Override
	public int getPhase() {
		return Integer.MAX_VALUE - 2;
	}

}
