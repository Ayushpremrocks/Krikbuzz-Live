package com.krikbuzz.summary;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** The three highlights (always computed, never model-written) and the fallback summary. */
public final class SummaryTemplates {

	private SummaryTemplates() {
	}

	static String plural(int n, String one, String many) {
		return n + " " + (n == 1 ? one : many);
	}

	static String ordinal(int n) {
		int mod100 = n % 100;
		String suffix = mod100 >= 11 && mod100 <= 13 ? "th" : switch (n % 10) {
			case 1 -> "st";
			case 2 -> "nd";
			case 3 -> "rd";
			default -> "th";
		};
		return n + suffix;
	}

	public static List<String> highlights(SummaryFacts f) {
		List<String> out = new ArrayList<>();
		if (f.topScorer() != null && f.topScorer().runs() > 0) {
			SummaryFacts.Batter b = f.topScorer();
			out.add(b.name() + " top-scored with " + b.runs() + (b.notOut() ? "*" : "") + " off " + b.balls()
					+ " balls (" + plural(b.fours(), "four", "fours") + ", " + plural(b.sixes(), "six", "sixes") + ").");
		}
		if (f.bestBowler() != null) {
			SummaryFacts.Bowler b = f.bestBowler();
			out.add(b.wickets() > 0
					? b.name() + " took " + b.wickets() + "/" + b.runs() + " in " + b.overs() + " overs."
					: "Tightest spell: " + b.name() + ", " + b.runs() + " runs from " + b.overs() + " overs.");
		}
		if (f.bigOver() != null) {
			out.add("The biggest over was the " + ordinal(f.bigOver().over()) + ", worth " + f.bigOver().runs()
					+ (f.bigOver().runs() == 1 ? " run." : " runs."));
		}
		// Always three: fill from the totals if a line above had nothing to say.
		if (out.size() < 3) {
			out.add(f.team() + " hit " + plural(f.fours(), "four", "fours") + " and " + plural(f.sixes(), "six", "sixes") + ".");
		}
		if (out.size() < 3) {
			out.add("Extras contributed " + f.extras() + " runs.");
		}
		if (out.size() < 3) {
			out.add(f.team() + " scored at " + String.format(Locale.ROOT, "%.2f", f.runRate()) + " an over.");
		}
		return List.copyOf(out.subList(0, 3));
	}

	public static String summary(SummaryFacts f) {
		String total = f.team() + " made " + f.runs() + "/" + f.wickets() + " in " + f.overs() + " overs";
		if (f.innings() == 1) {
			return total + ", setting " + f.opponent() + " a target of " + f.target() + ".";
		}
		return (total + " chasing " + f.target() + ". " + (f.result() == null ? "" : f.result() + ".")).strip();
	}

}
