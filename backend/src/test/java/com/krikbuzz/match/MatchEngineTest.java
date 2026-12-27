package com.krikbuzz.match;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

/** Plays whole editions with fixed seeds and checks every T20 rule holds on every ball. */
class MatchEngineTest {

	record Played(EditionSetup setup, List<Ball> balls, MatchState state) {
	}

	static Played play(long seed) {
		Random rng = new Random(seed);
		EditionSetup setup = MatchEngine.newEdition(1, rng);
		MatchState state = new MatchState(setup);
		List<Ball> balls = new ArrayList<>();
		while (!state.isComplete()) {
			Ball b = MatchEngine.next(state, rng).withSeq(balls.size() + 1, 0);
			state.apply(b);
			balls.add(b);
			assertThat(balls).hasSizeLessThan(400);
		}
		return new Played(setup, balls, state);
	}

	@Test
	void squadsAreElevenUniqueFictionalPlayersPerTeam() {
		assertThat(Squads.all()).hasSize(8);
		assertThat(Squads.allPlayers()).hasSize(88);
	}

	@ParameterizedTest
	@ValueSource(longs = { 1, 2, 3, 7, 42, 99, 123, 2026, 31337, 777777 })
	void everyEditionFollowsT20Rules(long seed) {
		Played p = play(seed);

		assertThat(p.state().isComplete()).isTrue();
		assertThat(p.state().result()).isNotBlank();
		for (MatchState.Innings inn : p.state().innings()) {
			assertThat(inn.legalBalls).isLessThanOrEqualTo(120);
			assertThat(inn.wickets).isLessThanOrEqualTo(10);
			assertThat(inn.bowlers.values()).allSatisfy(b -> assertThat(b.legalBalls).isLessThanOrEqualTo(24));
			assertThat(inn.batting).isNotEqualTo(inn.bowling);
		}
		// Sum of every ball's runs equals the innings totals.
		for (int i = 1; i <= p.state().innings().size(); i++) {
			int innings = i;
			int sum = p.balls().stream().filter(b -> b.innings() == innings).mapToInt(Ball::totalRuns).sum();
			assertThat(sum).isEqualTo(p.state().innings(i).runs);
		}
	}

	@ParameterizedTest
	@ValueSource(longs = { 5, 11, 17, 23, 29 })
	void noBowlerBowlsTwoOversInARowAndOversAreSixLegalBalls(long seed) {
		Played p = play(seed);
		Map<String, String> bowlerOfOver = new HashMap<>();
		Map<String, Integer> legalPerOver = new HashMap<>();
		for (Ball b : p.balls()) {
			String key = b.innings() + ":" + b.over();
			assertThat(bowlerOfOver.putIfAbsent(key, b.bowler())).isIn(null, b.bowler());
			if (b.isLegal()) {
				legalPerOver.merge(key, 1, Integer::sum);
				assertThat(b.ballInOver()).isEqualTo(legalPerOver.get(key));
			}
			String previous = bowlerOfOver.get(b.innings() + ":" + (b.over() - 1));
			if (previous != null) {
				assertThat(b.bowler()).isNotEqualTo(previous);
			}
			assertThat(b.over()).isBetween(1, 20);
		}
		assertThat(legalPerOver.values()).allSatisfy(n -> assertThat(n).isLessThanOrEqualTo(6));
	}

	@Test
	void chaseStopsOnTheBallThatReachesTheTarget() {
		int chasesWon = 0;
		for (long seed = 100; seed < 160; seed++) {
			Played p = play(seed);
			MatchState.Innings second = p.state().innings(2);
			if (second.runs >= p.state().target()) {
				chasesWon++;
				Ball last = p.balls().get(p.balls().size() - 1);
				assertThat(second.runs - last.totalRuns()).isLessThan(p.state().target());
			}
		}
		assertThat(chasesWon).isPositive();
	}

	@Test
	void freeHitDeliveriesCanOnlyProduceRunOuts() {
		for (long seed = 200; seed < 230; seed++) {
			play(seed).balls().stream().filter(Ball::freeHit).filter(Ball::isWicket)
				.forEach(b -> assertThat(b.wicketKind()).isEqualTo("runout"));
		}
	}

	@Test
	void scoresAreRealisticForT20() {
		int total = 0;
		int innings = 0;
		for (long seed = 300; seed < 400; seed++) {
			MatchState.Innings first = play(seed).state().innings(1);
			total += first.runs;
			innings++;
		}
		double average = total / (double) innings;
		assertThat(average).isBetween(130.0, 200.0);
	}

	@Test
	void sameSeedReplaysTheSameEdition() {
		assertThat(play(4242).balls()).isEqualTo(play(4242).balls());
	}

}
