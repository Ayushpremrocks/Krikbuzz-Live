package com.krikbuzz.match;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

/** Hand-built deliveries checked against the cricket rules the scorecard must follow. */
class MatchStateTest {

	static final Team HOME = new Team("Home XI", "HOM", IntStream.rangeClosed(1, 11).mapToObj(i -> "H" + i).toList());
	static final Team AWAY = new Team("Away XI", "AWY", IntStream.rangeClosed(1, 11).mapToObj(i -> "A" + i).toList());
	static final EditionSetup SETUP = new EditionSetup(1, HOME, AWAY, true);

	/** Builds balls against a live state so over numbers, strikers and ballInOver are realistic. */
	static final class Script {
		final MatchState state = new MatchState(SETUP);
		final List<Ball> balls = new ArrayList<>();
		String bowler = "A6";

		Script bowler(String name) {
			bowler = name;
			return this;
		}

		Script ball(int runsBat, String extraType, int extraRuns, String wicketKind, String playerOut, String fielder) {
			MatchState.Innings inn = state.current();
			boolean legal = !"wide".equals(extraType) && !"noball".equals(extraType);
			Ball b = new Ball(balls.size() + 1, 1, inn.number, inn.legalBalls / 6 + 1,
					state.legalInOver() + (legal ? 1 : 0), legal, state.striker(), state.nonStriker(), bowler, runsBat,
					extraType, extraRuns, wicketKind, playerOut, fielder, state.freeHitNext(), 0);
			state.apply(b);
			balls.add(b);
			return this;
		}

		Script runs(int... runs) {
			for (int r : runs) {
				ball(r, null, 0, null, null, null);
			}
			return this;
		}

		Script wicket(String kind, String fielder) {
			return ball(0, null, 0, kind, state.striker(), fielder);
		}
	}

	@Test
	void widesAndNoBallsAreNotLegalAndDoNotAdvanceTheOver() {
		Script s = new Script().runs(1).ball(0, "wide", 1, null, null, null).ball(2, "noball", 1, null, null, null);

		MatchState.Innings inn = s.state.current();
		assertThat(inn.legalBalls).isEqualTo(1);
		assertThat(inn.overs()).isEqualTo("0.1");
		assertThat(inn.runs).isEqualTo(5);
		assertThat(inn.wides).isEqualTo(1);
		assertThat(inn.noballs).isEqualTo(1);
		assertThat(s.balls.get(2).ballInOver()).isEqualTo(1);
		// The no-ball's runs off the bat count for the batter, and the ball counts as faced.
		assertThat(inn.batters.get("H2").runs).isEqualTo(2);
		assertThat(inn.batters.get("H2").balls).isEqualTo(1);
		assertThat(inn.bowlers.get("A6").runs).isEqualTo(5);
	}

	@Test
	void noBallGivesAFreeHitThatCarriesOverAWide() {
		Script s = new Script().ball(0, "noball", 1, null, null, null);
		assertThat(s.state.freeHitNext()).isTrue();

		s.ball(0, "wide", 1, null, null, null);
		assertThat(s.balls.get(1).freeHit()).isTrue();
		assertThat(s.state.freeHitNext()).isTrue();

		s.runs(0);
		assertThat(s.balls.get(2).freeHit()).isTrue();
		assertThat(s.state.freeHitNext()).isFalse();
	}

	@Test
	void oddRunsSwapStrikeAndTheOverEndSwapsAgain() {
		Script s = new Script().runs(1);
		assertThat(s.state.striker()).isEqualTo("H2");

		s.runs(0, 0, 0, 0, 2);
		// Over complete: strike swaps, so H1 faces the first ball of over 2.
		assertThat(s.state.striker()).isEqualTo("H1");
		assertThat(s.state.lastOverBowler()).isEqualTo("A6");
		assertThat(s.state.currentBowler()).isNull();
		assertThat(s.state.current().overRuns).containsEntry(1, 3);
	}

	@Test
	void boundariesDoNotSwapStrikeButOddByesDo() {
		Script s = new Script().runs(4);
		assertThat(s.state.striker()).isEqualTo("H1");
		s.ball(0, "bye", 1, null, null, null);
		assertThat(s.state.striker()).isEqualTo("H2");
		assertThat(s.state.current().byes).isEqualTo(1);
		assertThat(s.state.current().batters.get("H1").fours).isEqualTo(1);
	}

	@Test
	void maidenIsCountedOnlyWhenTheBowlerConcedesNothing() {
		Script s = new Script().runs(0, 0, 0, 0, 0).ball(0, "legbye", 1, null, null, null);

		assertThat(s.state.current().bowlers.get("A6").maidens).isEqualTo(1);
		assertThat(s.state.current().bowlers.get("A6").completedOvers()).isEqualTo(1);
	}

	@Test
	void wicketsRecordDismissalFallOfWicketAndBringInTheNextBatter() {
		Script s = new Script().runs(1, 2).wicket("caught", "A6");

		MatchState.Innings inn = s.state.current();
		assertThat(inn.wickets).isEqualTo(1);
		assertThat(inn.batters.get("H2").dismissal).isEqualTo("c & b A6");
		assertThat(inn.fallOfWickets).containsExactly(new MatchState.FallOfWicket(1, 3, "0.3", "H2"));
		assertThat(s.state.striker()).isEqualTo("H3");
		assertThat(inn.bowlers.get("A6").wickets).isEqualTo(1);
	}

	@Test
	void runOutIsNotCreditedToTheBowler() {
		Script s = new Script();
		s.ball(0, null, 0, "runout", "H2", "A3");

		assertThat(s.state.current().bowlers.get("A6").wickets).isZero();
		assertThat(s.state.current().batters.get("H2").dismissal).isEqualTo("run out (A3)");
		assertThat(s.state.nonStriker()).isEqualTo("H3");
	}

	@Test
	void tenWicketsEndTheInningsMidOverAndSetTheTarget() {
		Script s = new Script().runs(6, 1);
		for (int i = 0; i < 10; i++) {
			s.bowler(i < 4 ? "A6" : "A7").wicket("bowled", null);
		}
		MatchState.Innings first = s.state.innings(1);

		assertThat(first.complete).isTrue();
		assertThat(first.wickets).isEqualTo(10);
		assertThat(s.state.target()).isEqualTo(8);
		// The over in progress is closed on the runs made.
		assertThat(first.overRuns.values().stream().mapToInt(Integer::intValue).sum()).isEqualTo(7);
		assertThat(s.state.current().number).isEqualTo(2);
		assertThat(s.state.striker()).isEqualTo("A1");
	}

	@Test
	void chaseEndsTheMomentTheTargetIsReached() {
		Script s = new Script().runs(6);
		for (int i = 0; i < 10; i++) {
			s.wicket("lbw", null);
		}
		s.bowler("H6").runs(4, 4);

		assertThat(s.state.isComplete()).isTrue();
		assertThat(s.state.result()).isEqualTo("Away XI won by 10 wickets");
		assertThatThrownBy(() -> s.runs(1)).isInstanceOf(IllegalStateException.class);
	}

	@Test
	void equalScoresAreATie() {
		Script s = new Script().runs(4);
		for (int i = 0; i < 10; i++) {
			s.wicket("bowled", null);
		}
		s.bowler("H6").runs(2, 2);
		for (int i = 0; i < 10; i++) {
			s.wicket("bowled", null);
		}

		assertThat(s.state.result()).isEqualTo("Match tied");
	}

	@Test
	void stateRebuiltFromStoredBallsEqualsTheLiveState() {
		Script s = new Script().runs(1, 4, 0, 6).ball(0, "wide", 1, null, null, null).wicket("caught", "A2").runs(2, 3);

		MatchState rebuilt = MatchState.of(SETUP, s.balls);

		assertThat(rebuilt.current().runs).isEqualTo(s.state.current().runs);
		assertThat(rebuilt.current().wickets).isEqualTo(s.state.current().wickets);
		assertThat(rebuilt.striker()).isEqualTo(s.state.striker());
		assertThat(rebuilt.legalInOver()).isEqualTo(s.state.legalInOver());
		assertThat(rebuilt.current().runRate()).isEqualTo(s.state.current().runRate());
	}

	@Test
	void ballForTheWrongInningsIsRejected() {
		MatchState state = new MatchState(SETUP);
		Ball wrong = new Ball(1, 1, 2, 1, 1, true, "A1", "A2", "H6", 0, null, 0, null, null, null, false, 0);

		assertThatThrownBy(() -> state.apply(wrong)).isInstanceOf(IllegalStateException.class);
	}

}
