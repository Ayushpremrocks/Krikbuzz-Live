package com.krikbuzz.match;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Writes one ball in one transaction:
 * <ol>
 * <li>fence: {@code UPDATE matches SET last_seq = last_seq + 1 WHERE last_seq = expected}</li>
 * <li>on a new edition: insert it and prune ball data older than the retained editions</li>
 * <li>insert the ball (PK(match_id, seq) is the final guard)</li>
 * <li>on the over's first delivery: insert the over row (the prediction lock)</li>
 * <li>when the over or innings closes: record the over's runs</li>
 * <li>when the edition ends: record the result</li>
 * </ol>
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

	/** What was committed, and the messages to publish for it, in order. */
	public record Written(Ball ball, List<String> messages) {
	}

	private final MatchRepository repo;
	private final BallMessages messages;
	private final TransactionTemplate tx;
	private final Clock clock;

	public BallWriter(MatchRepository repo, BallMessages messages, TransactionTemplate tx, Clock clock) {
		this.repo = repo;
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

			if (overStarts) {
				repo.startOver(matchId, edition, ball.innings(), ball.over(), ball.seq());
			}
			Integer overRuns = state.innings(ball.innings()).overRuns.get(ball.over());
			if (overRuns != null) {
				repo.completeOver(matchId, edition, ball.innings(), ball.over(), overRuns);
			}

			List<String> out = new ArrayList<>();
			if (newEdition) {
				out.add(messages.editionStart(ball.seq(), state.setup()));
			}
			out.add(payload);
			if (inningsBefore == 1 && (state.current().number == 2 || state.isComplete())) {
				out.add(messages.inningsEnd(ball.seq(), state, 1));
			}
			if (state.isComplete()) {
				if (ball.innings() == 2) {
					out.add(messages.inningsEnd(ball.seq(), state, 2));
				}
				repo.finishEdition(matchId, edition, state.result(), now);
				out.add(messages.result(ball.seq(), state));
			}
			return new Written(ball, out);
		});
	}

	/** Admin restart: ends the edition now as abandoned. */
	public String abandon(String matchId, MatchState state, long lastSeq) {
		state.abandon();
		repo.finishEdition(matchId, state.setup().edition(), state.result(), clock.instant());
		return messages.result(lastSeq, state);
	}

}
