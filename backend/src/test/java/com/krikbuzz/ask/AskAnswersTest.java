package com.krikbuzz.ask;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.krikbuzz.match.Ball;
import com.krikbuzz.match.MatchState;

/** Every templated answer matches the scorecard the same balls produce. */
class AskAnswersTest {

	static String ask(Matches.Played m, AskQuery q) {
		return AskAnswers.answer(q, m.state(), m.balls());
	}

	@ParameterizedTest
	@ValueSource(longs = { 1, 7, 42, 2026 })
	void scoreAndChaseNumbersComeFromTheState(long seed) {
		Matches.Played m = Matches.chasing(seed);
		MatchState.Innings inn = m.state().current();
		String a = ask(m, AskQuery.of(AskTool.SCORE));
		assertThat(a).contains(inn.batting.name(), inn.runs + "/" + inn.wickets, inn.overs());
		int need = m.state().target() - inn.runs;
		int left = 120 - inn.legalBalls;
		assertThat(a).contains("need " + need + " from " + left);
		String rrr = String.format(Locale.ROOT, "%.2f", Math.round(need * 600.0 / left) / 100.0);
		assertThat(ask(m, AskQuery.of(AskTool.REQUIRED_RATE))).contains(rrr);
		assertThat(ask(m, AskQuery.of(AskTool.TARGET))).contains("The target is " + m.state().target());
	}

	@Test
	void topScorerIsTheHighestRunsAcrossTheMatchUnlessAnInningsIsGiven() {
		Matches.Played m = Matches.complete(42);
		MatchState.BatterLine best = m.state().innings().stream().flatMap(i -> i.batters.values().stream())
			.max(Comparator.comparingInt(b -> b.runs)).orElseThrow();
		String a = ask(m, AskQuery.of(AskTool.TOP_SCORER));
		assertThat(a).contains(Integer.toString(best.runs));
		MatchState.BatterLine best2 = m.state().innings(2).batters.values().stream()
			.max(Comparator.comparingInt(b -> b.runs)).orElseThrow();
		assertThat(ask(m, AskQuery.of(AskTool.TOP_SCORER).withInnings(2))).contains(Integer.toString(best2.runs), "innings 2");
	}

	@Test
	void aFinishedMatchAnswersWithTheResult() {
		Matches.Played m = Matches.complete(7);
		assertThat(ask(m, AskQuery.of(AskTool.RESULT))).startsWith("Result: " + m.state().result());
		assertThat(ask(m, AskQuery.of(AskTool.SCORE))).startsWith("Result: ");
		assertThat(ask(m, AskQuery.of(AskTool.CURRENT_BATTERS))).contains("match is over");
		assertThat(ask(m, AskQuery.of(AskTool.REQUIRED_RATE))).contains("chase is over");
	}

	@Test
	void inTheFirstInningsThereIsNoTargetOrRequiredRateYet() {
		Matches.Played m = Matches.firstInnings(3);
		assertThat(ask(m, AskQuery.of(AskTool.TARGET))).startsWith("No target yet");
		assertThat(ask(m, AskQuery.of(AskTool.REQUIRED_RATE))).startsWith("There's no required rate yet");
		assertThat(ask(m, AskQuery.of(AskTool.SCORE).withInnings(2))).startsWith("The second innings hasn't started yet");
		assertThat(ask(m, AskQuery.of(AskTool.RESULT))).startsWith("No result yet");
	}

	@Test
	void aPlayersFiguresAreFoundBySurnameWithATypoAndUnknownNamesAreSaidPlainly() {
		Matches.Played m = Matches.complete(42);
		MatchState.BatterLine b = m.state().innings(1).batters.values().iterator().next();
		String surname = PlayerNames.surname(b.name);
		String a = ask(m, new AskQuery(AskTool.BATTER_FIGURES, null, null, surname.toLowerCase(Locale.ROOT), null));
		assertThat(a).startsWith(b.name + " made " + b.runs + " off " + b.balls + " balls");
		String typo = surname.length() >= 5 ? surname.substring(0, surname.length() - 1) + "x" : surname;
		assertThat(ask(m, new AskQuery(AskTool.BATTER_FIGURES, null, null, typo, null))).startsWith(b.name);

		String unknown = ask(m, new AskQuery(AskTool.BATTER_FIGURES, null, null, "Virat <script>Kohli", null));
		assertThat(unknown).startsWith("I couldn't find a player called \"Virat scriptKohli\"").doesNotContain("<");
	}

	@Test
	void bowlingFiguresUseOversMaidensRunsWicketsAndEconomy() {
		Matches.Played m = Matches.complete(42);
		MatchState.BowlerLine b = m.state().innings(1).bowlers.values().stream()
			.max(Comparator.comparingInt(x -> x.wickets)).orElseThrow();
		String a = ask(m, new AskQuery(AskTool.BOWLER_FIGURES, null, null, b.name, null));
		assertThat(a).contains(b.name, MatchState.overs(b.legalBalls) + " overs", b.runs + " runs",
				b.wickets + (b.wickets == 1 ? " wicket" : " wickets"));
	}

	@Test
	void anOverSummaryListsEachBallAndAddsUpItsRuns() {
		Matches.Played m = Matches.complete(42);
		List<Ball> over3 = m.balls().stream().filter(b -> b.innings() == 1 && b.over() == 3).toList();
		int runs = over3.stream().mapToInt(Ball::totalRuns).sum();
		String a = ask(m, new AskQuery(AskTool.OVER_SUMMARY, 1, 3, null, null));
		assertThat(a).startsWith("Over 3 of innings 1, " + over3.getFirst().bowler() + " bowling: ")
			.contains(runs + (runs == 1 ? " run" : " runs"));
		String symbols = a.substring(a.indexOf("bowling: ") + "bowling: ".length(), a.lastIndexOf(". " + runs + " run"));
		assertThat(symbols.split(" ")).hasSize(over3.size());
		assertThat(ask(m, new AskQuery(AskTool.OVER_SUMMARY, 2, 20, null, null))).satisfiesAnyOf(
				s -> assertThat(s).startsWith("Over 20 of innings 2"), s -> assertThat(s).contains("hasn't been bowled"));
	}

	@Test
	void theLastOverIsTheLatestCompleteOne() {
		Matches.Played m = Matches.firstInnings(5);
		int legal = m.state().current().legalBalls;
		int lastComplete = legal / 6;
		assertThat(ask(m, AskQuery.of(AskTool.LAST_OVER))).startsWith("Over " + lastComplete + " of innings 1");
	}

	@Test
	void extrasAndBoundariesMatchTheInningsTotals() {
		Matches.Played m = Matches.complete(42);
		MatchState.Innings i1 = m.state().innings(1);
		assertThat(ask(m, AskQuery.of(AskTool.EXTRAS).withInnings(1))).contains(": " + i1.extras() + " (wides " + i1.wides);
		assertThat(ask(m, AskQuery.of(AskTool.BOUNDARIES).withInnings(1))).contains(i1.fours + " four", i1.sixes + " six");
	}

	@Test
	void beforeTheFirstBallEveryToolSaysSo() {
		Matches.Played m = Matches.until(9, s -> true);
		for (AskTool t : AskTool.values()) {
			if (t != AskTool.CANNOT_ANSWER) {
				assertThat(AskAnswers.answer(new AskQuery(t, null, 1, "x", null), m.state(), m.balls()))
					.contains("no balls have been bowled");
			}
		}
		assertThat(AskAnswers.answer(AskQuery.of(AskTool.SCORE), null, List.of())).contains("hasn't started");
	}

	@Test
	void refusalsSayClearlyWhatCanBeAsked() {
		for (AskQuery.Refusal r : AskQuery.Refusal.values()) {
			assertThat(AskAnswers.refusal(r)).contains("the score", "the result");
		}
		assertThat(AskAnswers.refusal(AskQuery.Refusal.PREDICTION)).startsWith("I can't predict");
	}

}
