package com.krikbuzz.ask;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.function.Predicate;

import com.krikbuzz.match.Ball;
import com.krikbuzz.match.EditionSetup;
import com.krikbuzz.match.MatchEngine;
import com.krikbuzz.match.MatchState;

/** Real simulated editions (fixed seeds), stopped wherever a test needs. */
final class Matches {

	record Played(EditionSetup setup, MatchState state, List<Ball> balls) {
	}

	private Matches() {
	}

	/** Bowls until {@code stop} holds for the state (or the match ends). */
	static Played until(long seed, Predicate<MatchState> stop) {
		Random rng = new Random(seed);
		EditionSetup setup = MatchEngine.newEdition(1, rng);
		MatchState state = new MatchState(setup);
		List<Ball> balls = new ArrayList<>();
		while (!state.isComplete() && !stop.test(state)) {
			Ball b = MatchEngine.next(state, rng).withSeq(balls.size() + 1, 0);
			state.apply(b);
			balls.add(b);
		}
		return new Played(setup, state, balls);
	}

	static Played complete(long seed) {
		return until(seed, s -> false);
	}

	/** Mid-chase: second innings, a few overs in. */
	static Played chasing(long seed) {
		return until(seed, s -> s.innings().size() == 2 && s.current().legalBalls >= 32);
	}

	/** First innings, mid-over. */
	static Played firstInnings(long seed) {
		return until(seed, s -> s.current().legalBalls >= 46);
	}

}
