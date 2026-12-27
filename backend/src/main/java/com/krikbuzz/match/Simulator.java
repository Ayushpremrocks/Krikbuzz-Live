package com.krikbuzz.match;

import java.security.SecureRandom;
import java.time.Clock;
import java.util.List;
import java.util.Random;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.random.RandomGenerator;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Bowls the demo match forever, one ball per interval, on whichever instance holds the lease.
 * Standbys retry the lease; a new holder resumes from the database (state is rebuilt by
 * replaying the edition's balls). Each edition gets a fresh random source.
 */
@Component
public class Simulator implements SmartLifecycle {

	public static final String MATCH = "demo";

	private static final Logger log = LoggerFactory.getLogger(Simulator.class);

	private final SimProperties props;
	private final SimulatorLease lease;
	private final MatchRepository repo;
	private final BallWriter writer;
	private final MatchPublisher publisher;
	private final Commentator commentator;
	private final StringRedisTemplate redis;
	private final Clock clock;

	private volatile boolean running;
	private volatile boolean holding;
	private Thread loop;
	private ScheduledExecutorService renewer;

	// Owned by the loop thread.
	private MatchState state;
	private int edition;
	private long lastSeq;
	private long lastBallAt;
	private boolean needsLoad = true;
	private RandomGenerator rng;

	public Simulator(SimProperties props, SimulatorLease lease, MatchRepository repo, BallWriter writer,
			MatchPublisher publisher, Commentator commentator, StringRedisTemplate redis, Clock clock) {
		this.props = props;
		this.lease = lease;
		this.repo = repo;
		this.writer = writer;
		this.publisher = publisher;
		this.commentator = commentator;
		this.redis = redis;
		this.clock = clock;
	}

	static String restartKey(String matchId) {
		return "krikbuzz:sim:restart:" + matchId;
	}

	/** Asks whichever instance holds the lease to end the edition on its next tick. */
	public void requestRestart() {
		redis.opsForValue().set(restartKey(MATCH), "1", props.leaseTtl().multipliedBy(10));
	}

	public boolean isHolding() {
		return holding;
	}

	@Override
	public void start() {
		if (!props.enabled()) {
			log.info("Simulator disabled on this instance");
			return;
		}
		running = true;
		renewer = Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().name("sim-lease").factory());
		long renewMs = props.leaseRenew().toMillis();
		renewer.scheduleAtFixedRate(this::renew, renewMs, renewMs, TimeUnit.MILLISECONDS);
		loop = Thread.ofVirtual().name("simulator").start(this::run);
	}

	private void renew() {
		if (holding && !lease.renew(MATCH)) {
			holding = false;
			log.warn("Lost the simulator lease");
		}
	}

	private void run() {
		while (running) {
			try {
				if (!holding) {
					if (lease.tryAcquire(MATCH)) {
						holding = true;
						needsLoad = true;
						log.info("Acquired the simulator lease as {}", lease.owner());
					}
					else {
						Thread.sleep(props.leaseRetry().toMillis());
						continue;
					}
				}
				if (needsLoad) {
					load();
				}
				long wait = lastBallAt + props.ballInterval().toMillis() - clock.millis();
				if (wait > 0) {
					Thread.sleep(Math.min(wait, 100));
					continue;
				}
				if (holding) {
					tick();
				}
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				return;
			}
			catch (BallWriter.StaleWriterException ex) {
				log.warn("{}; reloading from the database", ex.getMessage());
				needsLoad = true;
			}
			catch (RuntimeException ex) {
				log.error("Simulator tick failed; reloading from the database", ex);
				needsLoad = true;
				sleepQuietly(500);
			}
		}
	}

	/** Resumes from the database: the edition's balls rebuild the exact state. */
	private void load() {
		MatchRepository.MatchRow row = repo.match(MATCH).orElseThrow();
		lastSeq = row.lastSeq();
		edition = row.currentEdition();
		state = null;
		lastBallAt = clock.millis() - props.ballInterval().toMillis();
		if (edition > 0) {
			EditionSetup setup = repo.edition(MATCH, edition).orElseThrow();
			List<Ball> balls = repo.editionBalls(MATCH, edition);
			state = MatchState.of(setup, balls);
			if (!state.isComplete() && repo.editionResult(MATCH, edition).isPresent()) {
				state.abandon(); // ended early by an admin restart
			}
			if (!balls.isEmpty()) {
				lastBallAt = balls.get(balls.size() - 1).createdAt();
			}
		}
		rng = props.seed() != null ? new Random(props.seed() + edition) : new SecureRandom();
		needsLoad = false;
		log.info("Simulator resumed at seq {} (edition {})", lastSeq, edition);
	}

	private void tick() {
		if (Boolean.TRUE.equals(redis.delete(restartKey(MATCH))) && state != null && !state.isComplete()) {
			publisher.publish(MATCH, writer.abandon(MATCH, state, lastSeq));
			log.info("Edition {} abandoned by an admin", edition);
		}
		boolean newEdition = state == null || state.isComplete();
		MatchState working = state;
		if (newEdition) {
			if (props.seed() == null) {
				rng = new SecureRandom();
			}
			working = new MatchState(MatchEngine.newEdition(edition + 1, rng));
		}
		Ball draft = MatchEngine.next(working, rng);
		BallWriter.Written written = writer.write(MATCH, lastSeq, working, draft, newEdition, props.retainEditions());
		state = working;
		edition = working.setup().edition();
		lastSeq = written.ball().seq();
		lastBallAt = written.ball().createdAt();
		written.messages().forEach(m -> publisher.publish(MATCH, m));
		commentator.commentOn(MATCH, written.ball());
	}

	private static void sleepQuietly(long ms) {
		try {
			Thread.sleep(ms);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
		}
	}

	@Override
	public void stop() {
		running = false;
		if (loop != null) {
			loop.interrupt();
			try {
				loop.join(2000);
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
			}
		}
		if (renewer != null) {
			renewer.shutdownNow();
		}
		if (holding) {
			holding = false;
			lease.release(MATCH);
			log.info("Released the simulator lease");
		}
	}

	@Override
	public boolean isRunning() {
		return running;
	}

	/** Stops after the shutdown drain, so it keeps bowling while traffic moves away. */
	@Override
	public int getPhase() {
		return Integer.MAX_VALUE - 1;
	}

}
