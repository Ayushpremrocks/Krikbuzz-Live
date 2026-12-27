package com.krikbuzz.match;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The state of one edition, built only by applying its balls in order. This is the single
 * scoring function: the simulator, the WebSocket score snapshot, the REST scorecard and Ask all
 * read from it, so they can never disagree. Only legal balls count toward overs.
 */
public final class MatchState {

	public static final int MAX_LEGAL_BALLS = 120;
	public static final int MAX_WICKETS = 10;
	public static final int MAX_OVERS_PER_BOWLER = 4;

	public static final class BatterLine {
		public final String name;
		public int runs;
		public int balls;
		public int fours;
		public int sixes;
		public String dismissal; // null while not out

		BatterLine(String name) {
			this.name = name;
		}
	}

	public static final class BowlerLine {
		public final String name;
		public int legalBalls;
		public int runs;
		public int wickets;
		public int wides;
		public int noballs;
		public int maidens;

		BowlerLine(String name) {
			this.name = name;
		}

		public int completedOvers() {
			return legalBalls / 6;
		}
	}

	public record FallOfWicket(int wicket, int runs, String overs, String player) {
	}

	public static final class Innings {
		public final int number;
		public final Team batting;
		public final Team bowling;
		public int runs;
		public int wickets;
		public int legalBalls;
		public int wides;
		public int noballs;
		public int byes;
		public int legbyes;
		public int fours;
		public int sixes;
		public final Map<String, BatterLine> batters = new LinkedHashMap<>();
		public final Map<String, BowlerLine> bowlers = new LinkedHashMap<>();
		public final List<FallOfWicket> fallOfWickets = new ArrayList<>();
		/** Runs per over (1-based over number), extras included. */
		public final Map<Integer, Integer> overRuns = new LinkedHashMap<>();
		public int partnershipRuns;
		public int partnershipBalls;
		public boolean complete;

		Innings(int number, Team batting, Team bowling) {
			this.number = number;
			this.batting = batting;
			this.bowling = bowling;
		}

		public int extras() {
			return wides + noballs + byes + legbyes;
		}

		public String overs() {
			return MatchState.overs(legalBalls);
		}

		public double runRate() {
			return legalBalls == 0 ? 0 : Math.round(runs * 600.0 / legalBalls) / 100.0;
		}
	}

	private final EditionSetup setup;
	private final List<Innings> innings = new ArrayList<>();
	private String striker;
	private String nonStriker;
	private int nextBatter;
	/** Bowler of the over in progress; null between overs. */
	private String currentBowler;
	private String lastOverBowler;
	private int legalInOver;
	private int runsInOver;
	private int bowlerRunsInOver;
	private boolean freeHitNext;
	private Integer target;
	private String result;
	private boolean complete;
	private Ball lastBall;

	public MatchState(EditionSetup setup) {
		this.setup = setup;
		startInnings(1);
	}

	/** Builds the state of an edition from its balls: the pure scorecard function. */
	public static MatchState of(EditionSetup setup, List<Ball> balls) {
		MatchState state = new MatchState(setup);
		balls.forEach(state::apply);
		return state;
	}

	public static String overs(int legalBalls) {
		return (legalBalls / 6) + "." + (legalBalls % 6);
	}

	private void startInnings(int number) {
		Team bat = setup.battingTeam(number);
		Innings inn = new Innings(number, bat, setup.bowlingTeam(number));
		innings.add(inn);
		striker = bat.players().get(0);
		nonStriker = bat.players().get(1);
		inn.batters.put(striker, new BatterLine(striker));
		inn.batters.put(nonStriker, new BatterLine(nonStriker));
		nextBatter = 2;
		currentBowler = null;
		lastOverBowler = null;
		legalInOver = 0;
		runsInOver = 0;
		bowlerRunsInOver = 0;
		freeHitNext = false;
	}

	/** Applies one delivery. Balls must belong to this edition and arrive in seq order. */
	public void apply(Ball b) {
		if (complete) {
			throw new IllegalStateException("Edition " + setup.edition() + " is already complete");
		}
		Innings inn = current();
		if (b.innings() != inn.number) {
			throw new IllegalStateException("Ball " + b.seq() + " is for innings " + b.innings() + " but innings "
					+ inn.number + " is in progress");
		}
		lastBall = b;
		currentBowler = b.bowler();
		int total = b.totalRuns();
		inn.runs += total;
		runsInOver += total;
		inn.partnershipRuns += total;

		BatterLine batter = inn.batters.computeIfAbsent(b.batter(), BatterLine::new);
		BowlerLine bowler = inn.bowlers.computeIfAbsent(b.bowler(), BowlerLine::new);
		String extra = b.extraType();
		if (!"wide".equals(extra)) {
			batter.balls++;
			inn.partnershipBalls++;
		}
		batter.runs += b.runsBat();
		if (b.isBoundary()) {
			if (b.runsBat() == 4) {
				batter.fours++;
				inn.fours++;
			}
			else {
				batter.sixes++;
				inn.sixes++;
			}
		}
		int conceded = b.runsBat() + ("wide".equals(extra) || "noball".equals(extra) ? b.extraRuns() : 0);
		bowler.runs += conceded;
		bowlerRunsInOver += conceded;
		switch (extra == null ? "" : extra) {
			case "wide" -> {
				inn.wides += b.extraRuns();
				bowler.wides++;
			}
			case "noball" -> {
				inn.noballs += b.extraRuns();
				bowler.noballs++;
			}
			case "bye" -> inn.byes += b.extraRuns();
			case "legbye" -> inn.legbyes += b.extraRuns();
			default -> {
			}
		}
		if (b.isLegal()) {
			inn.legalBalls++;
			bowler.legalBalls++;
			legalInOver++;
		}

		// Batters swap ends on an odd number of runs actually run.
		int ran = (b.isBoundary() ? 0 : b.runsBat()) + switch (extra == null ? "" : extra) {
			case "bye", "legbye" -> b.extraRuns();
			case "wide" -> b.extraRuns() - 1;
			default -> 0;
		};
		if (ran % 2 == 1) {
			swapStrike();
		}

		if (b.isWicket()) {
			inn.wickets++;
			if (!"runout".equals(b.wicketKind())) {
				bowler.wickets++;
			}
			BatterLine out = inn.batters.computeIfAbsent(b.playerOut(), BatterLine::new);
			out.dismissal = dismissal(b);
			inn.fallOfWickets.add(new FallOfWicket(inn.wickets, inn.runs, inn.overs(), b.playerOut()));
			inn.partnershipRuns = 0;
			inn.partnershipBalls = 0;
			if (inn.wickets < MAX_WICKETS) {
				String incoming = inn.batting.players().get(nextBatter++);
				inn.batters.put(incoming, new BatterLine(incoming));
				if (b.playerOut().equals(striker)) {
					striker = incoming;
				}
				else {
					nonStriker = incoming;
				}
			}
		}
		// A no-ball earns a free hit; it carries over if the free-hit delivery is itself not legal.
		freeHitNext = "noball".equals(extra) || (b.freeHit() && !b.isLegal());

		boolean overDone = legalInOver == 6;
		boolean inningsDone = inn.wickets == MAX_WICKETS || inn.legalBalls == MAX_LEGAL_BALLS
				|| (inn.number == 2 && inn.runs >= target);
		if (overDone || inningsDone) {
			inn.overRuns.put(b.over(), runsInOver);
		}
		if (overDone) {
			if (bowlerRunsInOver == 0) {
				bowler.maidens++;
			}
			swapStrike();
			lastOverBowler = b.bowler();
			currentBowler = null;
			legalInOver = 0;
			runsInOver = 0;
			bowlerRunsInOver = 0;
		}
		if (inningsDone) {
			inn.complete = true;
			if (inn.number == 1) {
				target = inn.runs + 1;
				startInnings(2);
			}
			else {
				complete = true;
				result = resultText();
			}
		}
	}

	/** Ends the edition early (admin restart). */
	public void abandon() {
		complete = true;
		result = "Match abandoned";
	}

	private void swapStrike() {
		String t = striker;
		striker = nonStriker;
		nonStriker = t;
	}

	private String resultText() {
		Innings first = innings.get(0);
		Innings second = innings.get(1);
		if (second.runs > first.runs) {
			int wkts = MAX_WICKETS - second.wickets;
			return second.batting.name() + " won by " + wkts + (wkts == 1 ? " wicket" : " wickets");
		}
		if (second.runs < first.runs) {
			int margin = first.runs - second.runs;
			return first.batting.name() + " won by " + margin + (margin == 1 ? " run" : " runs");
		}
		return "Match tied";
	}

	private static String dismissal(Ball b) {
		return switch (b.wicketKind()) {
			case "bowled" -> "b " + b.bowler();
			case "lbw" -> "lbw b " + b.bowler();
			case "caught" -> b.bowler().equals(b.fielder()) ? "c & b " + b.bowler() : "c " + b.fielder() + " b " + b.bowler();
			case "stumped" -> "st " + b.fielder() + " b " + b.bowler();
			case "runout" -> "run out (" + b.fielder() + ")";
			default -> b.wicketKind();
		};
	}

	// ---- reads ----

	public EditionSetup setup() {
		return setup;
	}

	public Innings current() {
		return innings.get(innings.size() - 1);
	}

	public List<Innings> innings() {
		return List.copyOf(innings);
	}

	public Innings innings(int number) {
		return innings.get(number - 1);
	}

	public String striker() {
		return striker;
	}

	public String nonStriker() {
		return nonStriker;
	}

	public String currentBowler() {
		return currentBowler;
	}

	public String lastOverBowler() {
		return lastOverBowler;
	}

	public int legalInOver() {
		return legalInOver;
	}

	public boolean freeHitNext() {
		return freeHitNext;
	}

	public Integer target() {
		return target;
	}

	public boolean isComplete() {
		return complete;
	}

	public String result() {
		return result;
	}

	public Ball lastBall() {
		return lastBall;
	}

}
