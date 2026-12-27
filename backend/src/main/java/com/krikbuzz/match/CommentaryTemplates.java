package com.krikbuzz.match;

/**
 * Deterministic commentary from the ball's own fields only (the fallback that never fails).
 * The phrasing varies with the seq so consecutive lines do not repeat.
 */
public final class CommentaryTemplates {

	private CommentaryTemplates() {
	}

	private static String pick(long seq, String... options) {
		return options[(int) Math.floorMod(seq * 31 + 7, options.length)];
	}

	private static String surname(String name) {
		int dot = name.indexOf(". ");
		return dot >= 0 ? name.substring(dot + 2) : name;
	}

	public static String line(Ball b) {
		String bowler = surname(b.bowler());
		String batter = surname(b.batter());
		String head = bowler + " to " + batter + ", ";
		long s = b.seq();
		if (b.isWicket()) {
			String out = surname(b.playerOut());
			return head + switch (b.wicketKind()) {
				case "bowled" -> pick(s, "bowled him! The stumps are rattled.", "OUT, bowled! Through the gate.",
						"clean bowled! " + out + " has to go.");
				case "lbw" -> pick(s, "OUT, lbw! Trapped in front.", "given lbw! " + out + " looks back in disbelief.");
				case "caught" -> b.bowler().equals(b.fielder())
						? pick(s, "caught and bowled! " + bowler + " holds on.", "OUT! A sharp return catch.")
						: pick(s, "OUT! Caught by " + surname(b.fielder()) + ".",
								"taken! " + surname(b.fielder()) + " makes no mistake.");
				case "stumped" -> "stumped! " + surname(b.fielder()) + " whips the bails off.";
				case "runout" -> "run out! " + out + " is short of the crease. Direct work from " + surname(b.fielder()) + ".";
				default -> "OUT!";
			};
		}
		if ("wide".equals(b.extraType())) {
			return head + (b.extraRuns() > 1 ? "wide, and it races away for extras." : pick(s, "wide down the leg side.", "too wide, the umpire signals a wide."));
		}
		if ("noball".equals(b.extraType())) {
			return head + "no-ball! Free hit coming up" + (b.runsBat() > 0 ? ", and they take runs off it." : ".");
		}
		if ("bye".equals(b.extraType()) || "legbye".equals(b.extraType())) {
			String kind = "bye".equals(b.extraType()) ? "byes" : "leg byes";
			return head + pick(s, "they scamper through for " + kind + ".", "extras, " + kind + " added.");
		}
		String freeHit = b.freeHit() ? "Free hit: " : "";
		return freeHit + head + switch (b.runsBat()) {
			case 0 -> pick(s, "dot ball, defended solidly.", "beaten outside off!", "no run, straight to the fielder.",
					"good length, left alone.");
			case 1 -> pick(s, "worked away for a single.", "pushed into the gap, one run.", "quick single taken.");
			case 2 -> pick(s, "driven into the deep, they come back for two.", "two runs, good running.");
			case 3 -> "three runs, superb running between the wickets.";
			case 4 -> pick(s, "FOUR! Cracking drive through the covers.", "FOUR! Pulled away to the boundary.",
					"FOUR! Glanced fine, no chance for the fielder.");
			case 6 -> pick(s, "SIX! Launched over long-on!", "SIX! That is huge, into the stands.",
					"SIX! Picked up and dispatched over midwicket.");
			default -> "runs added.";
		};
	}

}
