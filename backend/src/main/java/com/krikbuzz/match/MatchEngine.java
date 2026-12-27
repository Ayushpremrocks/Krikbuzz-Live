package com.krikbuzz.match;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.random.RandomGenerator;

/**
 * Draws the next delivery for an edition. Pure apart from the random source, which is passed
 * in: production uses a fresh SecureRandom per edition, tests a fixed seed. Outcome odds shift
 * with the phase (powerplay, middle, death), the batter's position and chase pressure.
 */
public final class MatchEngine {

	private MatchEngine() {
	}

	/** Picks two different teams and a batting order for a new edition. */
	public static EditionSetup newEdition(int edition, RandomGenerator rng) {
		List<Team> pool = new ArrayList<>(Squads.all());
		Team home = pool.remove(rng.nextInt(pool.size()));
		Team away = pool.remove(rng.nextInt(pool.size()));
		return new EditionSetup(edition, home, away, rng.nextBoolean());
	}

	/** The next delivery (seq and commit time are filled in when it is written). */
	public static Ball next(MatchState state, RandomGenerator rng) {
		if (state.isComplete()) {
			throw new IllegalStateException("Edition is complete");
		}
		MatchState.Innings inn = state.current();
		int over = inn.legalBalls / 6 + 1;
		String bowler = state.currentBowler() != null ? state.currentBowler() : pickBowler(state, rng);
		String batter = state.striker();
		String nonStriker = state.nonStriker();
		boolean freeHit = state.freeHitNext();
		int position = inn.batting.players().indexOf(batter);

		// Phase and pressure shape the odds.
		double attack = over <= 6 ? 1.15 : over <= 15 ? 0.95 : 1.3;
		double wicketRisk = over <= 6 ? 0.040 : over <= 15 ? 0.038 : 0.060;
		if (position >= 7) {
			attack *= 0.7;
			wicketRisk *= 1.6;
		}
		if (inn.number == 2 && state.target() != null) {
			int ballsLeft = MatchState.MAX_LEGAL_BALLS - inn.legalBalls;
			double required = ballsLeft == 0 ? 99 : (state.target() - inn.runs) * 6.0 / ballsLeft;
			if (required > 10) {
				attack *= 1.2;
				wicketRisk *= 1.3;
			}
		}

		String extraType = null;
		int extraRuns = 0;
		int runsBat = 0;
		String wicketKind = null;
		String playerOut = null;
		String fielder = null;

		double r = rng.nextDouble();
		if (r < 0.035) {
			extraType = "wide";
			extraRuns = rng.nextDouble() < 0.03 ? 5 : 1;
		}
		else if (r < 0.043) {
			extraType = "noball";
			extraRuns = 1;
			runsBat = runsOffBat(rng, attack);
		}
		else {
			double w = rng.nextDouble();
			if (freeHit ? w < 0.01 : w < wicketRisk) {
				wicketKind = freeHit ? "runout" : wicketKind(rng);
				List<String> fielders = state.current().bowling.players();
				switch (wicketKind) {
					case "caught" -> fielder = fielders.get(rng.nextInt(fielders.size()));
					case "stumped" -> fielder = state.current().bowling.keeper();
					case "runout" -> fielder = fielders.get(rng.nextInt(fielders.size()));
					default -> {
					}
				}
				if ("caught".equals(wicketKind) && rng.nextDouble() < 0.1) {
					fielder = bowler; // caught and bowled
				}
				playerOut = "runout".equals(wicketKind) && rng.nextDouble() < 0.4 ? nonStriker : batter;
			}
			else {
				double x = rng.nextDouble();
				if (x < 0.015) {
					extraType = "bye";
					extraRuns = rng.nextDouble() < 0.8 ? 1 : 4;
				}
				else if (x < 0.035) {
					extraType = "legbye";
					extraRuns = rng.nextDouble() < 0.85 ? 1 : 2;
				}
				else {
					runsBat = runsOffBat(rng, attack);
				}
			}
		}
		boolean legal = !"wide".equals(extraType) && !"noball".equals(extraType);
		int ballInOver = state.legalInOver() + (legal ? 1 : 0);
		return new Ball(0, state.setup().edition(), inn.number, over, ballInOver, legal, batter, nonStriker, bowler,
				runsBat, extraType, extraRuns, wicketKind, playerOut, fielder, freeHit, 0);
	}

	private static int runsOffBat(RandomGenerator rng, double attack) {
		// Base: dot .38, 1 .34, 2 .09, 3 .01, 4 .12, 6 .06; attack moves weight from dots to boundaries.
		double four = 0.12 * attack;
		double six = 0.06 * attack;
		double dot = Math.max(0.15, 0.38 - (four + six - 0.18));
		double[] weights = { dot, 0.34, 0.09, 0.01, four, six };
		int[] runs = { 0, 1, 2, 3, 4, 6 };
		double total = 0;
		for (double w : weights) {
			total += w;
		}
		double x = rng.nextDouble() * total;
		for (int i = 0; i < weights.length; i++) {
			x -= weights[i];
			if (x < 0) {
				return runs[i];
			}
		}
		return 0;
	}

	private static String wicketKind(RandomGenerator rng) {
		double x = rng.nextDouble();
		if (x < 0.55) {
			return "caught";
		}
		if (x < 0.75) {
			return "bowled";
		}
		if (x < 0.88) {
			return "lbw";
		}
		if (x < 0.96) {
			return "runout";
		}
		return "stumped";
	}

	/**
	 * Any bowler with overs left who did not bowl the previous over. Preferring whoever has the
	 * most overs left keeps the attack spread, so with six bowlers a legal choice always exists.
	 */
	static String pickBowler(MatchState state, RandomGenerator rng) {
		MatchState.Innings inn = state.current();
		List<String> eligible = new ArrayList<>();
		for (String name : inn.bowling.bowlers()) {
			MatchState.BowlerLine line = inn.bowlers.get(name);
			int bowled = line == null ? 0 : line.completedOvers();
			if (bowled < MatchState.MAX_OVERS_PER_BOWLER && !name.equals(state.lastOverBowler())) {
				eligible.add(name);
			}
		}
		if (eligible.isEmpty()) {
			throw new IllegalStateException("No eligible bowler");
		}
		int mostLeft = eligible.stream().mapToInt(n -> remaining(inn, n)).max().orElseThrow();
		List<String> best = eligible.stream().filter(n -> remaining(inn, n) >= mostLeft - 1)
			.sorted(Comparator.naturalOrder()).toList();
		return best.get(rng.nextInt(best.size()));
	}

	private static int remaining(MatchState.Innings inn, String bowler) {
		MatchState.BowlerLine line = inn.bowlers.get(bowler);
		return MatchState.MAX_OVERS_PER_BOWLER - (line == null ? 0 : line.completedOvers());
	}

}
