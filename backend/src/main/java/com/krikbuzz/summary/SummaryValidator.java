package com.krikbuzz.summary;

import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.krikbuzz.match.Squads;
import com.krikbuzz.match.Team;

/**
 * Grounding check for a model-written innings summary: every number must be one of the facts'
 * numbers, every player and team named must be in the facts, and it must be short plain text.
 * Anything else is rejected and the template summary is used.
 */
public final class SummaryValidator {

	public static final int MAX_LENGTH = 320;

	private static final Pattern NUMBER = Pattern.compile("\\d+(?:\\.\\d+)?");
	private static final Pattern WORD = Pattern.compile("[A-Za-z]+");
	private static final Pattern FORBIDDEN = Pattern.compile("[<>@#{}\\[\\]`|]|https?:|www\\.|\\n\\s*\\n");
	private static final Map<String, Integer> NUMBER_WORDS = Map.ofEntries(Map.entry("one", 1), Map.entry("two", 2),
			Map.entry("three", 3), Map.entry("four", 4), Map.entry("five", 5), Map.entry("six", 6),
			Map.entry("seven", 7), Map.entry("eight", 8), Map.entry("nine", 9), Map.entry("ten", 10),
			Map.entry("eleven", 11), Map.entry("twelve", 12), Map.entry("twenty", 20), Map.entry("fifty", 50),
			Map.entry("hundred", 100), Map.entry("century", 100), Map.entry("half", -1));

	private SummaryValidator() {
	}

	static String surname(String name) {
		int dot = name.indexOf(". ");
		return dot >= 0 ? name.substring(dot + 2) : name;
	}

	/** The numbers a summary may use, as written ("18.2", "164", "7"). */
	static Set<String> allowedNumbers(SummaryFacts f) {
		Set<String> n = new HashSet<>();
		java.util.function.Consumer<Object> add = v -> {
			if (v != null) {
				n.add(v.toString());
			}
		};
		add.accept(f.runs());
		add.accept(f.wickets());
		add.accept(f.overs());
		add.accept(f.fours());
		add.accept(f.sixes());
		add.accept(f.extras());
		add.accept(f.target());
		add.accept(String.format(Locale.ROOT, "%.2f", f.runRate()));
		if (f.overs().endsWith(".0")) {
			add.accept(f.overs().substring(0, f.overs().length() - 2));
		}
		if (f.topScorer() != null) {
			add.accept(f.topScorer().runs());
			add.accept(f.topScorer().balls());
			add.accept(f.topScorer().fours());
			add.accept(f.topScorer().sixes());
		}
		if (f.bestBowler() != null) {
			add.accept(f.bestBowler().wickets());
			add.accept(f.bestBowler().runs());
			add.accept(f.bestBowler().overs());
			if (f.bestBowler().overs().endsWith(".0")) {
				add.accept(f.bestBowler().overs().substring(0, f.bestBowler().overs().length() - 2));
			}
		}
		if (f.bigOver() != null) {
			add.accept(f.bigOver().over());
			add.accept(f.bigOver().runs());
		}
		if (f.result() != null) {
			Matcher m = NUMBER.matcher(f.result());
			while (m.find()) {
				n.add(m.group());
			}
		}
		return n;
	}

	public static Optional<String> validate(String raw, SummaryFacts f) {
		if (raw == null) {
			return Optional.empty();
		}
		String text = raw.strip().replaceAll("\\s+", " ");
		if (text.length() < 20 || text.length() > MAX_LENGTH || FORBIDDEN.matcher(raw).find()) {
			return Optional.empty();
		}
		Set<String> numbers = allowedNumbers(f);
		Matcher m = NUMBER.matcher(text);
		while (m.find()) {
			if (!numbers.contains(m.group())) {
				return Optional.empty();
			}
		}
		Set<String> words = new HashSet<>();
		Matcher w = WORD.matcher(text);
		while (w.find()) {
			words.add(w.group());
			Integer n = NUMBER_WORDS.get(w.group().toLowerCase(Locale.ROOT));
			if (n != null && !numbers.contains(Integer.toString(n))) {
				return Optional.empty();
			}
		}
		Set<String> allowedSurnames = new HashSet<>();
		if (f.topScorer() != null) {
			allowedSurnames.add(surname(f.topScorer().name()));
		}
		if (f.bestBowler() != null) {
			allowedSurnames.add(surname(f.bestBowler().name()));
		}
		for (String p : Squads.allPlayers()) {
			String s = surname(p);
			if (!allowedSurnames.contains(s) && words.contains(s)) {
				return Optional.empty();
			}
		}
		for (Team t : Squads.all()) {
			boolean inFacts = t.name().equals(f.team()) || t.name().equals(f.opponent());
			String nickname = t.name().substring(t.name().indexOf(' ') + 1);
			if (!inFacts && (words.contains(nickname) || words.contains(t.shortName()))) {
				return Optional.empty();
			}
		}
		// A chase summary must not contradict the result: the winner named must be the real one.
		if (f.result() != null && f.result().contains(" won")) {
			String winner = f.result().substring(0, f.result().indexOf(" won"));
			String loser = winner.equals(f.team()) ? f.opponent() : f.team();
			String loserNick = loser.substring(loser.indexOf(' ') + 1);
			if (text.matches("(?s).*\\b" + Pattern.quote(loserNick) + "\\b[^.]*\\b(won|win|triumph|victory)\\b.*")) {
				return Optional.empty();
			}
		}
		return Optional.of(text);
	}

}
