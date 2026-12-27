package com.krikbuzz.match;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import com.krikbuzz.prediction.Bucket;
import com.krikbuzz.prediction.PredictionRepository;
import com.krikbuzz.prediction.PredictionWindow;

/**
 * Writes one ball in one transaction:
 * <ol>
 * <li>fence: {@code UPDATE matches SET last_seq = last_seq + 1 WHERE last_seq = expected}</li>
 * <li>on a new edition: insert it and prune ball data older than the retained editions</li>
 * <li>insert the ball (PK(match_id, seq) is the final guard)</li>
 * <li>on the over's first delivery: insert the over row (the prediction lock)</li>
 * <li>when the over or innings closes: record the over's runs and score its pending predictions</li>
 * <li>when an innings ends: close it to new predictions and void what is pending for it (only overs
 * that never started are left)</li>
 * <li>when the edition ends: record the result</li>
 * </ol>
 * Prediction transactions read the {@code matches} row FOR SHARE, so they wait for this one and
 * then see the over's row: a prediction can never slip in after the first delivery. Both sides
 * first queue on an advisory lock so a stream of predictions cannot starve the ball.
 * The caller publishes the returned messages only after this commits.
 */
@Component
public class BallWriter {

	/** A stale writer lost the fencing check: another instance wrote since our last read. */
	public static class StaleWriterException extends RuntimeException {
		StaleWriterException(long expected) {
			super("last_seq moved past " + expected + ": another simulator is writing");
		}
	}

	/**
	 * What was committed, and the messages to publish for it, in order.
	 *
	 * @param leaderboardChanged predictions were scored, so the leaderboard should be re-sent
	 */
	/** {@code endedInnings}: the innings this ball finished (usually none; 1 or 2 at an innings end). */
	public record Written(Ball ball, List<String> messages, boolean leaderboardChanged, List<Integer> endedInnings) {
	}

	private final MatchRepository repo;
	private final PredictionRepository predictions;
	private final BallMessages messages;
	private final TransactionTemplate tx;
	private final Clock clock;

	public BallWriter(MatchRepository repo, PredictionRepository predictions, BallMessages messages,
			TransactionTemplate tx, Clock clock) {
		this.repo = repo;
		this.predictions = predictions;
		this.messages = messages;
		this.tx = tx;
		this.clock = clock;
	}

	/**
	 * @param state     the edition's state before this ball; it is advanced in place. If this
	 *                  throws, the caller must rebuild the state from the database.
	 * @param newEdition true when {@code draft} is the first ball of {@code state}'s edition
	 */
	public Written write(String matchId, long expectedSeq, MatchState state, Ball draft, boolean newEdition,
			int retainEditions) {
		return tx.execute(status -> {
			int edition = state.setup().edition();
			repo.enterWriteQueue(matchId);
			if (!repo.advanceSeq(matchId, expectedSeq, edition)) {
				throw new StaleWriterException(expectedSeq);
			}
			Instant now = clock.instant();
			if (newEdition) {
				repo.insertEdition(matchId, state.setup(), now);
				repo.pruneEditionsBefore(matchId, edition - retainEditions + 1);
			}
			boolean overStarts = state.currentBowler() == null;
			int inningsBefore = state.current().number;
			Ball ball = draft.withSeq(expectedSeq + 1, now.toEpochMilli());
			state.apply(ball);
			String payload = messages.ball(matchId, ball, state);
			repo.insertBall(matchId, ball, payload);

			List<String> out = new ArrayList<>();
			if (newEdition) {
				out.add(messages.editionStart(ball.seq(), state.setup()));
			}
			out.add(payload);

			if (overStarts) {
				repo.startOver(matchId, edition, ball.innings(), ball.over(), ball.seq()); // the lock
				out.add(messages.predictionWindow(ball.seq(), edition, ball.innings(), ball.over(), "locked"));
			}
			boolean scored = false;
			List<Integer> ended = new ArrayList<>();
			Integer overRuns = state.innings(ball.innings()).overRuns.get(ball.over());
			if (overRuns != null) {
				repo.completeOver(matchId, edition, ball.innings(), ball.over(), overRuns);
				scored = predictions.scoreOver(matchId, edition, ball.innings(), ball.over(), overRuns, now) > 0;
				out.add(messages.predictionScored(ball.seq(), edition, ball.innings(), ball.over(), overRuns,
						Bucket.of(overRuns).wire()));
			}

			boolean firstInningsEnded = inningsBefore == 1 && (state.current().number == 2 || state.isComplete());
			if (firstInningsEnded) {
				predictions.closeInnings(matchId, edition, 1);
				predictions.voidPending(matchId, edition, 1, now);
				out.add(messages.inningsEnd(ball.seq(), state, 1));
				ended.add(1);
			}
			if (state.isComplete()) {
				if (ball.innings() == 2) {
					out.add(messages.inningsEnd(ball.seq(), state, 2));
					ended.add(2);
				}
				predictions.closeInnings(matchId, edition, 2);
				predictions.voidPending(matchId, edition, null, now);
				repo.finishEdition(matchId, edition, state.result(), now);
				out.add(messages.result(ball.seq(), state));
			}
			if (overStarts || firstInningsEnded || state.isComplete()) {
				PredictionWindow next = PredictionWindow.next(edition, state);
				out.add(messages.predictionWindow(ball.seq(), next.edition(), next.innings(), next.over(), "open"));
			}
			return new Written(ball, out, scored, List.copyOf(ended));
		});
	}

	/**
	 * Admin restart: ends the edition now as abandoned. Holds the {@code matches} row so no
	 * prediction lands mid-way, and voids everything still pending, the over in progress included.
	 *
	 * @return the messages to publish
	 */
	public List<String> abandon(String matchId, MatchState state, long lastSeq) {
		return tx.execute(status -> {
			repo.enterWriteQueue(matchId);
			repo.lockMatch(matchId);
			Instant now = clock.instant();
			int edition = state.setup().edition();
			state.abandon();
			repo.finishEdition(matchId, edition, state.result(), now);
			predictions.closeInnings(matchId, edition, 2);
			predictions.voidPending(matchId, edition, null, now);
			PredictionWindow next = PredictionWindow.next(edition, state);
			return List.of(messages.result(lastSeq, state),
					messages.predictionWindow(lastSeq, next.edition(), next.innings(), next.over(), "open"));
		});
	}

}
