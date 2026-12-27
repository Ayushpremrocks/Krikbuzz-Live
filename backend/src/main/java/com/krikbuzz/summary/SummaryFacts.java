package com.krikbuzz.summary;

import java.util.Comparator;
import java.util.Map;
import java.util.Optional;

import com.krikbuzz.match.MatchState;

/**
 * An immutable snapshot of one finished innings, taken on the bowling thread the moment it
 * ends. Everything the highlights and the model may use is here, and nothing else.
 */
public record SummaryFacts(int edition, int innings, String team, String opponent, int runs, int wickets,
		String overs, double runRate, int fours, int sixes, int extras, Batter topScorer, Bowler bestBowler,
		BigOver bigOver, Integer target, String result) {

	public record Batter(String name, int runs, int balls, int fours, int sixes, boolean notOut) {
	}

	public record Bowler(String name, int wickets, int runs, String overs, double economy) {
	}

	public record BigOver(int over, int runs) {
	}

	public static SummaryFacts of(MatchState state, int number) {
		MatchState.Innings inn = state.innings(number);
		Batter top = inn.batters.values().stream()
			.max(Comparator.<MatchState.BatterLine>comparingInt(b -> b.runs).thenComparingInt(b -> -b.balls))
			.map(b -> new Batter(b.name, b.runs, b.balls, b.fours, b.sixes, b.dismissal == null))
			.orElse(null);
		Bowler best = inn.bowlers.values().stream()
			.filter(b -> b.legalBalls > 0)
			.max(Comparator.<MatchState.BowlerLine>comparingInt(b -> b.wickets)
				.thenComparingDouble(b -> -(b.runs * 6.0 / b.legalBalls)))
			.map(b -> new Bowler(b.name, b.wickets, b.runs, MatchState.overs(b.legalBalls),
					Math.round(b.runs * 600.0 / b.legalBalls) / 100.0))
			.orElse(null);
		Optional<Map.Entry<Integer, Integer>> big = inn.overRuns.entrySet().stream()
			.max(Comparator.<Map.Entry<Integer, Integer>>comparingInt(Map.Entry::getValue)
				.thenComparingInt(e -> -e.getKey()));
		Integer target = number == 2 ? state.target() : (state.target() != null ? state.target() : inn.runs + 1);
		String result = number == 2 && state.isComplete() ? state.result() : null;
		return new SummaryFacts(state.setup().edition(), number, inn.batting.name(), inn.bowling.name(), inn.runs,
				inn.wickets, inn.overs(), inn.runRate(), inn.fours, inn.sixes, inn.extras(), top, best,
				big.map(e -> new BigOver(e.getKey(), e.getValue())).orElse(null), target, result);
	}

}
