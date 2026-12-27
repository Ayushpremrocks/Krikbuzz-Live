package com.krikbuzz.ask;

import java.util.Arrays;
import java.util.Optional;

/**
 * The typed tools Ask can run. The model (or the keyword router) only picks one and its
 * arguments; the server computes the answer from the match data and writes it from a template.
 */
public enum AskTool {

	SCORE("score", "The score of an innings: runs, wickets, overs, run rate, and what the chase needs.", true, false, false),
	RUN_RATE("run_rate", "The current run rate of an innings.", true, false, false),
	REQUIRED_RATE("required_rate", "Runs needed, balls left and the required run rate in the chase.", false, false, false),
	TARGET("target", "The target the chasing team must reach.", false, false, false),
	TOP_SCORER("top_scorer", "The batter with the most runs (the whole match unless an innings is given).", true, false, false),
	TOP_WICKET_TAKER("top_wicket_taker", "The bowler with the most wickets (the whole match unless an innings is given).", true, false, false),
	BATTER_FIGURES("batter_figures", "One player's batting: runs, balls, fours, sixes, strike rate, how out.", true, true, false),
	BOWLER_FIGURES("bowler_figures", "One player's bowling: overs, maidens, runs, wickets, economy.", true, true, false),
	LAST_OVER("last_over", "Ball by ball summary of the most recently completed over.", true, false, false),
	OVER_SUMMARY("over_summary", "Ball by ball summary of one numbered over (1-20).", true, false, true),
	FALL_OF_WICKETS("fall_of_wickets", "When each wicket fell in an innings.", true, false, false),
	EXTRAS("extras", "Extras conceded in an innings: wides, no-balls, byes, leg-byes.", true, false, false),
	PARTNERSHIP("partnership", "The current partnership between the two batters at the crease.", false, false, false),
	BOUNDARIES("boundaries", "Fours and sixes hit in an innings.", true, false, false),
	CURRENT_BATTERS("current_batters", "Who is batting now and who is on strike.", false, false, false),
	CURRENT_BOWLER("current_bowler", "Who is bowling now, with figures.", false, false, false),
	RESULT("result", "The match result, or that it is still in progress.", false, false, false),
	CANNOT_ANSWER("cannot_answer",
			"Use when the question is not answerable from this match's data: predictions, opinions, other matches, real-world players, or anything off topic.",
			false, false, false);

	private final String wireName;
	private final String description;
	private final boolean usesInnings;
	private final boolean needsPlayer;
	private final boolean needsOver;

	AskTool(String wireName, String description, boolean usesInnings, boolean needsPlayer, boolean needsOver) {
		this.wireName = wireName;
		this.description = description;
		this.usesInnings = usesInnings;
		this.needsPlayer = needsPlayer;
		this.needsOver = needsOver;
	}

	public String wireName() {
		return wireName;
	}

	public String description() {
		return description;
	}

	public boolean usesInnings() {
		return usesInnings;
	}

	public boolean needsPlayer() {
		return needsPlayer;
	}

	public boolean needsOver() {
		return needsOver;
	}

	public static Optional<AskTool> fromWire(String name) {
		return Arrays.stream(values()).filter(t -> t.wireName.equals(name)).findFirst();
	}

}
