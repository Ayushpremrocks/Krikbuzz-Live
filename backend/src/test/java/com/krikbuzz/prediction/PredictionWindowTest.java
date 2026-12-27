package com.krikbuzz.prediction;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Random;

import org.junit.jupiter.api.Test;

import com.krikbuzz.match.Ball;
import com.krikbuzz.match.MatchEngine;
import com.krikbuzz.match.MatchState;

class PredictionWindowTest {

	private long seq;

	private Ball legal(MatchState s, int runs) {
		Ball d = MatchEngine.next(s, new Random(1));
		return new Ball(++seq, d.edition(), d.innings(), d.over(), s.legalInOver() + 1, true, d.batter(), d.nonStriker(),
				d.bowler(), runs, null, 0, null, null, null, false, seq);
	}

	private Ball wide(MatchState s) {
		Ball d = MatchEngine.next(s, new Random(1));
		return new Ball(++seq, d.edition(), d.innings(), d.over(), s.legalInOver(), false, d.batter(), d.nonStriker(),
				d.bowler(), 0, "wide", 1, null, null, null, false, seq);
	}

	private Ball wicket(MatchState s) {
		Ball d = MatchEngine.next(s, new Random(1));
		return new Ball(++seq, d.edition(), d.innings(), d.over(), s.legalInOver() + 1, true, d.batter(), d.nonStriker(),
				d.bowler(), 0, null, 0, "bowled", d.batter(), null, false, seq);
	}

	private MatchState fresh() {
		return new MatchState(MatchEngine.newEdition(4, new Random(3)));
	}

	@Test
	void beforeAnyBallTheFirstOverOfTheNextEditionIsOpen() {
		assertThat(PredictionWindow.next(0, null)).isEqualTo(new PredictionWindow(1, 1, 1, 0));
	}

	@Test
	void betweenOversTheNextOverLocksWithTheNextDelivery() {
		MatchState s = fresh();
		assertThat(PredictionWindow.next(4, s)).isEqualTo(new PredictionWindow(4, 1, 1, 0));
		for (int i = 0; i < 6; i++) {
			s.apply(legal(s, 1));
		}
		assertThat(PredictionWindow.next(4, s)).isEqualTo(new PredictionWindow(4, 1, 2, 0));
	}

	@Test
	void duringAnOverTheFollowingOverIsOpenAndExtrasDoNotCountAsBallsLeft() {
		MatchState s = fresh();
		s.apply(wide(s));
		assertThat(PredictionWindow.next(4, s)).isEqualTo(new PredictionWindow(4, 1, 2, 6));
		s.apply(legal(s, 0));
		s.apply(legal(s, 4));
		assertThat(PredictionWindow.next(4, s)).isEqualTo(new PredictionWindow(4, 1, 2, 4));
	}

	@Test
	void whenTheFirstInningsEndsTheChaseOpensAtOverOne() {
		MatchState s = fresh();
		while (s.current().number == 1) {
			s.apply(wicket(s));
		}
		assertThat(PredictionWindow.next(4, s)).isEqualTo(new PredictionWindow(4, 2, 1, 0));
	}

	@Test
	void duringTheLastOverOfTheChaseTheNextEditionIsShownButNotYetAvailable() {
		MatchState s = fresh();
		while (s.current().number == 1) {
			s.apply(wicket(s));
		}
		// Innings 2: dot balls (the target of 1 is never reached) up to the 20th over.
		while (s.current().legalBalls < 19 * 6 + 1) {
			s.apply(legal(s, 0));
		}
		assertThat(PredictionWindow.next(4, s)).isEqualTo(new PredictionWindow(5, 1, 1, 5, false));
	}

	@Test
	void aCompleteEditionOpensTheNextOne() {
		MatchState s = fresh();
		s.abandon();
		assertThat(PredictionWindow.next(4, s)).isEqualTo(new PredictionWindow(5, 1, 1, 0));
	}

}
