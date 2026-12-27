package com.krikbuzz.ask;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.TreeMap;
import java.util.stream.Collectors;

import com.krikbuzz.match.Ball;
import com.krikbuzz.match.MatchState;

/**
 * Writes every Ask answer from a template over the match state (the same pure reducer as the
 * scorecard). No model output ever reaches the answer, so no number in it can be invented.
 */
public final class AskAnswers {

	static final String SCOPE = "I can answer questions about this match: the score, run rate, target and required rate, "
			+ "top scorer and wicket takers, a player's batting or bowling, an over, fall of wickets, extras, "
			+ "the partnership, boundaries, who is batting or bowling, and the result.";

	private AskAnswers() {
	}

	private static String rate(double r) {
		return String.format(Locale.ROOT, "%.2f", r);
	}

	private static String overs(int legalBalls) {
		return MatchState.overs(legalBalls);
	}

	private static String join(List<String> parts) {
		if (parts.size() <= 1) {
			return String.join("", parts);
		}
		return String.join(", ", parts.subList(0, parts.size() - 1)) + " and " + parts.get(parts.size() - 1);
	}

	/** Echo of user input in an answer: letters, spaces and dots only, short. */
	static String safeEcho(String raw) {
		String s = raw == null ? "" : raw.replaceAll("[^\\p{L} .'-]", "").strip();
		return s.length() > 30 ? s.substring(0, 30) : s;
	}

	public static String answer(AskQuery q, MatchState s, List<Ball> balls) {
		if (q.tool() == AskTool.CANNOT_ANSWER) {
			return refusal(q.reason());
		}
		if (s == null) {
			return "The match hasn't started yet: no balls have been bowled.";
		}
		if (balls.isEmpty()) {
			return "Edition " + s.setup().edition() + " is about to start: no balls have been bowled yet.";
		}
		if (q.innings() != null && q.innings() > s.innings().size()) {
			MatchState.Innings first = s.innings(1);
			return "The second innings hasn't started yet: " + first.batting.name() + " are " + first.runs + "/"
					+ first.wickets + " after " + first.overs() + " overs.";
		}
		MatchState.Innings inn = q.innings() == null ? s.current() : s.innings(q.innings());
		return switch (q.tool()) {
			case SCORE -> q.innings() == null && s.isComplete() ? result(s) : score(s, inn);
			case RUN_RATE -> runRate(inn);
			case REQUIRED_RATE -> requiredRate(s);
			case TARGET -> target(s);
			case TOP_SCORER -> topScorer(s, q.innings());
			case TOP_WICKET_TAKER -> topWicketTaker(s, q.innings());
			case BATTER_FIGURES -> player(s, q, true);
			case BOWLER_FIGURES -> player(s, q, false);
			case LAST_OVER -> lastOver(s, inn, balls, q.innings() == null);
			case OVER_SUMMARY -> overSummary(inn, balls, q.over());
			case FALL_OF_WICKETS -> fallOfWickets(inn);
			case EXTRAS -> "Extras in " + inn.batting.name() + "' innings: " + inn.extras() + " (wides " + inn.wides
					+ ", no-balls " + inn.noballs + ", byes " + inn.byes + ", leg-byes " + inn.legbyes + ").";
			case PARTNERSHIP -> partnership(s);
			case BOUNDARIES -> inn.batting.name() + " have hit " + inn.fours + (inn.fours == 1 ? " four" : " fours")
					+ " and " + inn.sixes + (inn.sixes == 1 ? " six" : " sixes") + " in innings " + inn.number + ".";
			case CURRENT_BATTERS -> currentBatters(s);
			case CURRENT_BOWLER -> currentBowler(s);
			case RESULT -> s.isComplete() ? result(s) : "No result yet, the match is in progress. " + score(s, s.current());
			case CANNOT_ANSWER -> refusal(q.reason());
		};
	}

	static String refusal(AskQuery.Refusal reason) {
		AskQuery.Refusal r = reason == null ? AskQuery.Refusal.UNKNOWN : reason;
		return switch (r) {
			case PREDICTION -> "I can't predict what will happen; I only report what has happened in this match. " + SCOPE;
			case OPINION -> "I don't give opinions, only facts from this match. " + SCOPE;
			case OTHER_MATCH -> "I only know about this match, not other matches or real-world players. " + SCOPE;
			case OFF_TOPIC, UNKNOWN -> "Sorry, I can't answer that from the match data. " + SCOPE;
		};
	}

	static String result(MatchState s) {
		StringBuilder b = new StringBuilder("Result: ").append(s.result()).append('.');
		for (MatchState.Innings inn : s.innings()) {
			b.append(' ').append(inn.batting.name()).append(' ').append(inn.runs).append('/').append(inn.wickets)
				.append(" (").append(inn.overs()).append(" ov)").append(inn.number == 1 ? ";" : ".");
		}
		String text = b.toString();
		return text.endsWith(";") ? text.substring(0, text.length() - 1) + "." : text;
	}

	static String score(MatchState s, MatchState.Innings inn) {
		String team = inn.batting.name();
		if (inn.legalBalls == 0 && inn.runs == 0 && inn.wickets == 0 && !inn.complete) {
			String need = inn.number == 2 && s.target() != null ? ": they need " + s.target() + " to win." : ".";
			return team + " haven't scored yet in innings " + inn.number + need;
		}
		String line = inn.complete
				? team + " made " + inn.runs + "/" + inn.wickets + " in " + inn.overs() + " overs."
				: team + " are " + inn.runs + "/" + inn.wickets + " after " + inn.overs() + " overs (run rate "
						+ rate(inn.runRate()) + ").";
		if (inn.number == 2 && !inn.complete && s.target() != null) {
			int need = s.target() - inn.runs;
			int left = MatchState.MAX_LEGAL_BALLS - inn.legalBalls;
			line += " They need " + need + " from " + left + (left == 1 ? " ball." : " balls.");
		}
		return line;
	}

	static String runRate(MatchState.Innings inn) {
		if (inn.legalBalls == 0) {
			return "No legal balls have been bowled in innings " + inn.number + " yet, so there's no run rate.";
		}
		return inn.batting.name() + "' run rate is " + rate(inn.runRate()) + " (" + inn.runs + " runs in "
				+ inn.overs() + " overs).";
	}

	static String requiredRate(MatchState s) {
		if (s.isComplete()) {
			return "The chase is over. " + result(s);
		}
		if (s.target() == null) {
			MatchState.Innings first = s.innings(1);
			return "There's no required rate yet: " + first.batting.name() + " are batting first ("
					+ first.runs + "/" + first.wickets + " after " + first.overs() + " overs).";
		}
		MatchState.Innings inn = s.current();
		int need = s.target() - inn.runs;
		int left = MatchState.MAX_LEGAL_BALLS - inn.legalBalls;
		double rrr = left == 0 ? 0 : need * 6.0 / left;
		return inn.batting.name() + " need " + need + " from " + left + " balls: a required rate of "
				+ rate(Math.round(rrr * 100) / 100.0) + " (current rate " + rate(inn.runRate()) + ").";
	}

	static String target(MatchState s) {
		MatchState.Innings first = s.innings(1);
		if (s.target() == null) {
			return "No target yet: " + first.batting.name() + " are batting first, " + first.runs + "/"
					+ first.wickets + " after " + first.overs() + " overs.";
		}
		return "The target is " + s.target() + ": " + first.batting.name() + " made " + first.runs + "/"
				+ first.wickets + " in " + first.overs() + " overs.";
	}

	private static List<MatchState.Innings> scope(MatchState s, Integer innings) {
		return innings == null ? s.innings() : List.of(s.innings(innings));
	}

	static String topScorer(MatchState s, Integer innings) {
		List<MatchState.BatterLine> all = new ArrayList<>();
		scope(s, innings).forEach(i -> all.addAll(i.batters.values()));
		int best = all.stream().mapToInt(b -> b.runs).max().orElse(0);
		if (best == 0) {
			return "Nobody has scored a run off the bat yet.";
		}
		List<MatchState.BatterLine> top = all.stream().filter(b -> b.runs == best).toList();
		String where = innings == null ? "" : " in innings " + innings;
		if (top.size() == 1) {
			MatchState.BatterLine b = top.getFirst();
			return "Top scorer" + where + ": " + b.name + " with " + b.runs + " off " + b.balls + " balls"
					+ (b.dismissal == null ? " (not out)." : ".");
		}
		return join(top.stream().map(b -> b.name + " (" + b.balls + " balls)").toList()) + " are joint top scorers"
				+ where + " with " + best + " each.";
	}

	static String topWicketTaker(MatchState s, Integer innings) {
		List<MatchState.BowlerLine> all = new ArrayList<>();
		scope(s, innings).forEach(i -> all.addAll(i.bowlers.values()));
		int best = all.stream().mapToInt(b -> b.wickets).max().orElse(0);
		String where = innings == null ? "" : " in innings " + innings;
		if (best == 0) {
			return "No bowler has taken a wicket yet" + where + ".";
		}
		List<MatchState.BowlerLine> top = all.stream().filter(b -> b.wickets == best)
			.sorted(Comparator.comparingInt(b -> b.runs)).toList();
		if (top.size() == 1) {
			MatchState.BowlerLine b = top.getFirst();
			return "Most wickets" + where + ": " + b.name + " with " + b.wickets + "/" + b.runs + " from "
					+ overs(b.legalBalls) + " overs.";
		}
		return join(top.stream().map(b -> b.name + " (" + b.wickets + "/" + b.runs + ")").toList())
				+ " share the most wickets" + where + ", " + best + " each.";
	}

	private static Optional<MatchState.BatterLine> battingLine(MatchState s, String name, Integer innings) {
		return scope(s, innings).stream().map(i -> i.batters.get(name)).filter(java.util.Objects::nonNull).findFirst();
	}

	private static Optional<MatchState.BowlerLine> bowlingLine(MatchState s, String name, Integer innings) {
		return scope(s, innings).stream().map(i -> i.bowlers.get(name)).filter(java.util.Objects::nonNull).findFirst();
	}

	static String batting(MatchState.BatterLine b) {
		double sr = b.balls == 0 ? 0 : Math.round(b.runs * 10000.0 / b.balls) / 100.0;
		return b.name + " made " + b.runs + " off " + b.balls + " balls (" + b.fours + "x4, " + b.sixes
				+ "x6, strike rate " + rate(sr) + ")" + (b.dismissal == null ? ", not out." : ": " + b.dismissal + ".");
	}

	static String bowling(MatchState.BowlerLine b) {
		double econ = b.legalBalls == 0 ? 0 : Math.round(b.runs * 600.0 / b.legalBalls) / 100.0;
		return b.name + " has bowled " + overs(b.legalBalls) + " overs: " + b.maidens + " maidens, " + b.runs
				+ " runs, " + b.wickets + (b.wickets == 1 ? " wicket" : " wickets") + " (economy " + rate(econ) + ").";
	}

	static String player(MatchState s, AskQuery q, boolean battingFirst) {
		Optional<String> name = PlayerNames.resolve(q.player(), s.setup());
		if (name.isEmpty()) {
			String asked = safeEcho(q.player());
			return "I couldn't find " + (asked.isEmpty() ? "that player" : "a player called \"" + asked + "\"")
					+ " in this match. The teams are " + s.setup().home().name() + " and " + s.setup().away().name() + ".";
		}
		String n = name.get();
		Optional<MatchState.BatterLine> bat = battingLine(s, n, q.innings());
		Optional<MatchState.BowlerLine> bowl = bowlingLine(s, n, q.innings());
		if (battingFirst && bat.isPresent()) {
			return batting(bat.get());
		}
		if (!battingFirst && bowl.isPresent()) {
			return bowling(bowl.get());
		}
		// Asked about the other discipline: answer with what the player has done.
		if (bat.isPresent()) {
			return n + " hasn't bowled" + (q.innings() == null ? "" : " in innings " + q.innings()) + ". " + batting(bat.get());
		}
		if (bowl.isPresent()) {
			return n + " hasn't batted" + (q.innings() == null ? "" : " in innings " + q.innings()) + ". " + bowling(bowl.get());
		}
		return n + " hasn't batted or bowled" + (q.innings() == null ? " in this match yet." : " in innings " + q.innings() + ".");
	}

	static String symbol(Ball b) {
		if (b.isWicket()) {
			return "W";
		}
		if ("wide".equals(b.extraType())) {
			return b.extraRuns() > 1 ? b.extraRuns() + "wd" : "wd";
		}
		if ("noball".equals(b.extraType())) {
			return "nb" + (b.runsBat() > 0 ? "+" + b.runsBat() : "");
		}
		if ("bye".equals(b.extraType())) {
			return b.extraRuns() + "b";
		}
		if ("legbye".equals(b.extraType())) {
			return b.extraRuns() + "lb";
		}
		return b.runsBat() == 0 ? "." : Integer.toString(b.runsBat());
	}

	private static TreeMap<Integer, List<Ball>> overs(List<Ball> balls, int innings) {
		return balls.stream().filter(b -> b.innings() == innings)
			.collect(Collectors.groupingBy(Ball::over, TreeMap::new, Collectors.toList()));
	}

	private static boolean finished(List<Ball> over, MatchState.Innings inn, int overNo, int lastOverNo) {
		long legal = over.stream().filter(Ball::isLegal).count();
		return legal == 6 || (inn.complete && overNo == lastOverNo);
	}

	static String describeOver(int innings, int overNo, List<Ball> over, boolean inProgress) {
		int runs = over.stream().mapToInt(Ball::totalRuns).sum();
		long wickets = over.stream().filter(Ball::isWicket).count();
		String symbols = over.stream().map(AskAnswers::symbol).collect(Collectors.joining(" "));
		return "Over " + overNo + " of innings " + innings + (inProgress ? " (in progress)" : "") + ", "
				+ over.getFirst().bowler() + " bowling: " + symbols + ". " + runs + (runs == 1 ? " run" : " runs")
				+ (wickets == 0 ? "" : ", " + wickets + (wickets == 1 ? " wicket" : " wickets"))
				+ (inProgress ? " so far." : ".");
	}

	static String lastOver(MatchState s, MatchState.Innings inn, List<Ball> balls, boolean defaultInnings) {
		TreeMap<Integer, List<Ball>> overs = overs(balls, inn.number);
		int lastNo = overs.isEmpty() ? 0 : overs.lastKey();
		for (var e : overs.descendingMap().entrySet()) {
			if (finished(e.getValue(), inn, e.getKey(), lastNo)) {
				return describeOver(inn.number, e.getKey(), e.getValue(), false);
			}
		}
		if (defaultInnings && inn.number == 2) {
			return lastOver(s, s.innings(1), balls, false);
		}
		return "No over has been completed yet in innings " + inn.number + ".";
	}

	static String overSummary(MatchState.Innings inn, List<Ball> balls, Integer overNo) {
		if (overNo == null || overNo < 1 || overNo > 20) {
			return "Which over? Overs are numbered 1 to 20.";
		}
		TreeMap<Integer, List<Ball>> overs = overs(balls, inn.number);
		List<Ball> over = overs.get(overNo);
		if (over == null) {
			return "Over " + overNo + " hasn't been bowled in innings " + inn.number + ".";
		}
		boolean done = finished(over, inn, overNo, overs.lastKey());
		return describeOver(inn.number, overNo, over, !done);
	}

	static String fallOfWickets(MatchState.Innings inn) {
		if (inn.fallOfWickets.isEmpty()) {
			return "No wickets have fallen in innings " + inn.number + ".";
		}
		return "Fall of wickets, " + inn.batting.name() + ": " + inn.fallOfWickets.stream()
			.map(f -> f.wicket() + "-" + f.runs() + " (" + f.player() + ", " + f.overs() + " ov)")
			.collect(Collectors.joining(", ")) + ".";
	}

	static String partnership(MatchState s) {
		if (s.isComplete()) {
			return "The match is over. " + result(s);
		}
		MatchState.Innings inn = s.current();
		if (s.striker() == null || s.nonStriker() == null) {
			return "There's no partnership in progress right now.";
		}
		return "The current partnership between " + s.striker() + " and " + s.nonStriker() + " is " + inn.partnershipRuns
				+ (inn.partnershipRuns == 1 ? " run" : " runs") + " off " + inn.partnershipBalls + " balls.";
	}

	static String currentBatters(MatchState s) {
		if (s.isComplete()) {
			return "Nobody is batting: the match is over. " + result(s);
		}
		MatchState.Innings inn = s.current();
		if (s.striker() == null) {
			return "Nobody is at the crease right now.";
		}
		return line(inn, s.striker()) + " and " + line(inn, s.nonStriker()) + " are batting for " + inn.batting.name()
				+ "; " + s.striker() + " is on strike.";
	}

	private static String line(MatchState.Innings inn, String name) {
		MatchState.BatterLine b = inn.batters.get(name);
		return b == null ? name : name + " (" + b.runs + " off " + b.balls + ")";
	}

	static String currentBowler(MatchState s) {
		if (s.isComplete()) {
			return "Nobody is bowling: the match is over. " + result(s);
		}
		MatchState.Innings inn = s.current();
		String bowler = s.currentBowler();
		if (bowler == null) {
			String last = s.lastOverBowler();
			MatchState.BowlerLine b = last == null ? null : inn.bowlers.get(last);
			return b == null ? "A new over is about to start." : "Between overs. " + last + " bowled the last one; " + bowling(b);
		}
		MatchState.BowlerLine b = inn.bowlers.get(bowler);
		return b == null ? bowler + " is bowling for " + inn.bowling.name() + "." : bowling(b) + " Bowling now for "
				+ inn.bowling.name() + ".";
	}

}
