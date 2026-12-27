package com.krikbuzz.ai;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.krikbuzz.match.Ball;
import com.krikbuzz.match.Squads;

class CommentaryValidatorTest {

	// Two real squad names so the "other player" check has something to catch.
	static final List<String> HAWKS = Squads.all().get(1).players();
	static final String BOWLER = HAWKS.get(6);
	static final String BATTER = Squads.all().get(0).players().get(0);
	static final String OTHER = Squads.all().get(2).players().get(3);

	static String sur(String n) {
		return CommentaryValidator.surname(n);
	}

	static Ball four() {
		return new Ball(10, 1, 1, 3, 2, true, BATTER, "X. Y", BOWLER, 4, null, 0, null, null, null, false, 0);
	}

	static Ball dot() {
		return new Ball(11, 1, 1, 3, 3, true, BATTER, "X. Y", BOWLER, 0, null, 0, null, null, null, false, 0);
	}

	static Ball caught() {
		String fielder = HAWKS.get(2);
		return new Ball(12, 1, 1, 3, 4, true, BATTER, "X. Y", BOWLER, 0, null, 0, "caught", BATTER, fielder, false, 0);
	}

	@Test
	void acceptsAGroundedLineAndStripsQuotes() {
		String line = "\"" + sur(BATTER) + " drives " + sur(BOWLER) + " through the covers for four!\"";
		assertThat(CommentaryValidator.validate(line, four())).contains(sur(BATTER) + " drives " + sur(BOWLER)
				+ " through the covers for four!");
	}

	@Test
	void rejectsAnyNumberOtherThanThisBallsRuns() {
		assertThat(CommentaryValidator.validate(sur(BATTER) + " cracks it for 4, a fine shot.", four())).isPresent();
		assertThat(CommentaryValidator.validate(sur(BATTER) + " cracks it for 4, now 87 for 2.", four())).isEmpty();
		assertThat(CommentaryValidator.validate(sur(BATTER) + " smashes six over long on!", four())).isEmpty();
		assertThat(CommentaryValidator.validate("A century stand is in sight for " + sur(BATTER), four())).isEmpty();
	}

	@Test
	void rejectsAPlayerOrTeamNotInThisBall() {
		assertThat(CommentaryValidator.validate(sur(OTHER) + " watches as " + sur(BATTER) + " hits four.", four())).isEmpty();
		assertThat(CommentaryValidator.validate(sur(BATTER) + " hits four, the " + Squads.all().get(3).name().split(" ")[1]
				+ " will be worried.", four())).isEmpty();
	}

	@Test
	void rejectsAWicketOrBoundaryThatDidNotHappen() {
		assertThat(CommentaryValidator.validate("Edged and caught! " + sur(BATTER) + " walks back.", dot())).isEmpty();
		assertThat(CommentaryValidator.validate(sur(BATTER) + " finds the boundary with ease.", dot())).isEmpty();
		assertThat(CommentaryValidator.validate("Free hit coming up after that from " + sur(BOWLER), dot())).isEmpty();
		assertThat(CommentaryValidator.validate("Beaten! " + sur(BOWLER) + " finds the outside edge's neighbour.", dot()))
			.isPresent();
	}

	@Test
	void aWicketLineMustSayItIsAWicket() {
		assertThat(CommentaryValidator.validate(sur(BATTER) + " plays a lovely shot.", caught())).isEmpty();
		assertThat(CommentaryValidator.validate("Taken! " + sur(BATTER) + " is caught off " + sur(BOWLER) + ".", caught()))
			.isPresent();
	}

	@ParameterizedTest
	@ValueSource(strings = { "", "short", "Line one\nline two of the commentary",
			"Visit https://example.com for more cricket", "Great shot #cricket from the batter",
			"<b>Great shot</b> from the batter today",
			"This line is far too long to be a single line of commentary because it keeps going and going and going well past one hundred and forty characters" })
	void rejectsLinesThatAreNotOneShortPlainLine(String line) {
		assertThat(CommentaryValidator.validate(line, dot())).isEmpty();
	}

	@Test
	void commonWordsThatAreAlsoSurnamesOnlyCountWhenCapitalised() {
		assertThat(CommentaryValidator.validate("No run, nothing more to be had there.", dot())).isPresent();
	}

}
