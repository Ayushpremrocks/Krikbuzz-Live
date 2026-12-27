package com.krikbuzz.prediction;

import com.krikbuzz.match.MatchState;

/**
 * The over fans should predict next, from the match state. Pure, so the REST "open" endpoint and
 * the simulator's {@code prediction_window} messages agree.
 *
 * @param ballsUntilLock legal balls left in the over being bowled; 0 means the predicted over
 *                       starts, and locks, with the next delivery
 * @param available      false only during the chase's 20th over: nothing in this edition can
 *                       still be predicted, and the next edition only takes predictions once
 *                       this one ends (predictions bind to the current edition until then)
 */
public record PredictionWindow(int edition, int innings, int over, int ballsUntilLock, boolean available) {

	PredictionWindow(int edition, int innings, int over, int ballsUntilLock) {
		this(edition, innings, over, ballsUntilLock, true);
	}

	public static final int OVERS = 20;

	/** @param state the current edition's state, or null before the first ball ever */
	public static PredictionWindow next(int currentEdition, MatchState state) {
		if (state == null || state.isComplete()) {
			return new PredictionWindow(currentEdition + 1, 1, 1, 0);
		}
		MatchState.Innings inn = state.current();
		int completedOvers = inn.legalBalls / 6;
		if (state.currentBowler() == null) {
			return new PredictionWindow(currentEdition, inn.number, completedOvers + 1, 0);
		}
		int remaining = 6 - state.legalInOver();
		int nextOver = completedOvers + 2;
		if (nextOver <= OVERS) {
			return new PredictionWindow(currentEdition, inn.number, nextOver, remaining);
		}
		return inn.number == 1 ? new PredictionWindow(currentEdition, 2, 1, remaining)
				: new PredictionWindow(currentEdition + 1, 1, 1, remaining, false);
	}

}
