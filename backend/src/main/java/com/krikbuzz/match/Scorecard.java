package com.krikbuzz.match;

import java.util.ArrayList;
import java.util.List;

/** JSON view of {@link MatchState} for the detail endpoint (and Ask in Phase 6). */
public record Scorecard(List<InningsCard> innings, Integer target, String result, boolean complete) {

	public record BattingRow(String name, int runs, int balls, int fours, int sixes, double strikeRate,
			String dismissal) {
	}

	public record BowlingRow(String name, String overs, int maidens, int runs, int wickets, double economy, int wides,
			int noballs) {
	}

	public record Extras(int wides, int noballs, int byes, int legbyes, int total) {
	}

	public record InningsCard(int number, String battingTeam, String bowlingTeam, int runs, int wickets, String overs,
			double runRate, Extras extras, List<BattingRow> batting, List<String> didNotBat, List<BowlingRow> bowling,
			List<MatchState.FallOfWicket> fallOfWickets, int partnershipRuns, int partnershipBalls, boolean complete) {
	}

	public static Scorecard of(MatchState state) {
		List<InningsCard> cards = new ArrayList<>();
		for (MatchState.Innings inn : state.innings()) {
			List<BattingRow> batting = inn.batters.values().stream()
				.map(b -> new BattingRow(b.name, b.runs, b.balls, b.fours, b.sixes,
						b.balls == 0 ? 0 : Math.round(b.runs * 10000.0 / b.balls) / 100.0,
						b.dismissal == null ? "not out" : b.dismissal))
				.toList();
			List<String> didNotBat = inn.batting.players().stream().filter(p -> !inn.batters.containsKey(p)).toList();
			List<BowlingRow> bowling = inn.bowlers.values().stream()
				.map(b -> new BowlingRow(b.name, MatchState.overs(b.legalBalls), b.maidens, b.runs, b.wickets,
						b.legalBalls == 0 ? 0 : Math.round(b.runs * 600.0 / b.legalBalls) / 100.0, b.wides, b.noballs))
				.toList();
			cards.add(new InningsCard(inn.number, inn.batting.name(), inn.bowling.name(), inn.runs, inn.wickets,
					inn.overs(), inn.runRate(), new Extras(inn.wides, inn.noballs, inn.byes, inn.legbyes, inn.extras()),
					batting, didNotBat, bowling, List.copyOf(inn.fallOfWickets), inn.partnershipRuns,
					inn.partnershipBalls, inn.complete));
		}
		return new Scorecard(cards, state.target(), state.result(), state.isComplete());
	}

}
