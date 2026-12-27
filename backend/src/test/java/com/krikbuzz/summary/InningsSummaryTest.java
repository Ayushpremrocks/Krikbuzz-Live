package com.krikbuzz.summary;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Random;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.krikbuzz.match.Ball;
import com.krikbuzz.match.MatchEngine;
import com.krikbuzz.match.MatchState;
import com.krikbuzz.match.Squads;

/** Facts, highlights, templates and the grounding check, over real simulated editions. */
class InningsSummaryTest {

	static MatchState play(long seed) {
		Random rng = new Random(seed);
		MatchState s = new MatchState(MatchEngine.newEdition(1, rng));
		int seq = 0;
		while (!s.isComplete()) {
			Ball b = MatchEngine.next(s, rng).withSeq(++seq, 0);
			s.apply(b);
		}
		return s;
	}

	@ParameterizedTest
	@ValueSource(longs = { 1, 2, 3, 7, 42, 99, 2026 })
	void everyInningsGetsExactlyThreeHighlightsFromItsOwnNumbers(long seed) {
		MatchState s = play(seed);
		for (int inn = 1; inn <= s.innings().size(); inn++) {
			SummaryFacts f = SummaryFacts.of(s, inn);
			var h = SummaryTemplates.highlights(f);
			assertThat(h).hasSize(3).doesNotHaveDuplicates().allSatisfy(line -> assertThat(line).isNotBlank());
			// The highlights themselves pass the same grounding check a model's text must.
			assertThat(SummaryValidator.validate(String.join(" ", h), f)).as(String.join(" | ", h)).isPresent();
			assertThat(SummaryValidator.validate(SummaryTemplates.summary(f), f)).isPresent();
		}
	}

	@Test
	void factsMatchTheScorecard() {
		MatchState s = play(42);
		MatchState.Innings first = s.innings(1);
		SummaryFacts f = SummaryFacts.of(s, 1);
		assertThat(f.runs()).isEqualTo(first.runs);
		assertThat(f.target()).isEqualTo(first.runs + 1);
		assertThat(f.topScorer().runs()).isEqualTo(first.batters.values().stream().mapToInt(b -> b.runs).max().orElseThrow());
		assertThat(f.bestBowler().wickets()).isEqualTo(first.bowlers.values().stream().mapToInt(b -> b.wickets).max().orElseThrow());
		assertThat(f.bigOver().runs()).isEqualTo(first.overRuns.values().stream().mapToInt(Integer::intValue).max().orElseThrow());
		assertThat(SummaryTemplates.summary(f)).contains(f.team() + " made " + f.runs() + "/" + f.wickets(),
				"target of " + f.target());

		SummaryFacts chase = SummaryFacts.of(s, 2);
		assertThat(chase.result()).isEqualTo(s.result());
		assertThat(SummaryTemplates.summary(chase)).endsWith(s.result() + ".");
	}

	@Test
	void rejectsInventedNumbersPlayersTeamsAndAWrongWinner() {
		MatchState s = play(7);
		SummaryFacts f = SummaryFacts.of(s, 2);
		String ok = SummaryTemplates.summary(f);
		assertThat(SummaryValidator.validate(ok, f)).contains(ok);
		assertThat(SummaryValidator.validate(ok + " A record 999 was set.", f)).isEmpty();
		String stranger = Squads.allPlayers().stream()
			.filter(p -> !p.equals(f.topScorer().name()) && !p.equals(f.bestBowler().name()))
			.findFirst().orElseThrow();
		assertThat(SummaryValidator.validate(ok + " " + SummaryValidator.surname(stranger) + " starred.", f)).isEmpty();
		String otherTeam = Squads.all().stream().map(t -> t.name())
			.filter(n -> !n.equals(f.team()) && !n.equals(f.opponent())).findFirst().orElseThrow();
		assertThat(SummaryValidator.validate(ok + " The " + otherTeam.split(" ")[1] + " watched on.", f)).isEmpty();
		if (s.result().contains(" won")) {
			String winner = s.result().substring(0, s.result().indexOf(" won"));
			String loser = winner.equals(f.team()) ? f.opponent() : f.team();
			assertThat(SummaryValidator.validate("A tense chase ended as " + loser + " won it at the death.", f)).isEmpty();
		}
		assertThat(SummaryValidator.validate("Too short", f)).isEmpty();
		assertThat(SummaryValidator.validate(ok + " #cricket", f)).isEmpty();
	}

	@Test
	void ordinalsReadNaturally() {
		assertThat(SummaryTemplates.ordinal(1)).isEqualTo("1st");
		assertThat(SummaryTemplates.ordinal(2)).isEqualTo("2nd");
		assertThat(SummaryTemplates.ordinal(3)).isEqualTo("3rd");
		assertThat(SummaryTemplates.ordinal(11)).isEqualTo("11th");
		assertThat(SummaryTemplates.ordinal(12)).isEqualTo("12th");
		assertThat(SummaryTemplates.ordinal(20)).isEqualTo("20th");
	}

}
