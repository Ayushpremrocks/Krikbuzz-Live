package com.krikbuzz.ai;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.krikbuzz.match.Ball;
import com.krikbuzz.match.Squads;
import com.krikbuzz.match.Team;

/**
 * Grounding check for a model-written line. It is rejected (the template is used instead) if it
 * names any player or team not in this ball, uses any number other than this ball's runs, claims
 * a wicket or boundary that did not happen, or is not one short plain line.
 */
public final class CommentaryValidator {

	public static final int MAX_LENGTH = 140;

	private static final Map<String, Integer> NUMBER_WORDS = Map.ofEntries(Map.entry("zero", 0),
			Map.entry("one", 1), Map.entry("two", 2), Map.entry("three", 3), Map.entry("four", 4),
			Map.entry("five", 5), Map.entry("six", 6), Map.entry("seven", 7), Map.entry("eight", 8),
			Map.entry("nine", 9), Map.entry("ten", 10), Map.entry("eleven", 11), Map.entry("twelve", 12),
			Map.entry("twenty", 20), Map.entry("thirty", 30), Map.entry("forty", 40), Map.entry("fifty", 50),
			Map.entry("hundred", 100), Map.entry("century", 100), Map.entry("double", 2), Map.entry("triple", 3),
			Map.entry("maximum", 6));

	private static final Pattern WORD = Pattern.compile("[A-Za-z]+");

	private static final Pattern DIGITS = Pattern.compile("\\d+");

	private static final Pattern WICKET_CLAIM = Pattern.compile(
			"(?i)\\b(wicket|dismissed|howzat|lbw|stumped|run out|walks back|caught|bowled him|clean bowled|"
					+ "departs|has to go)\\b|\\bOUT\\b");

	private static final Pattern WICKET_WORDS = Pattern.compile(
			"(?i)\\b(out|wicket|dismissed|gone|bowled|caught|lbw|stumped|run out|departs|taken|holds on)\\b");

	private static final Pattern BOUNDARY_CLAIM = Pattern.compile("(?i)\\b(boundary|maximum|rope)\\b");

	private static final Pattern FORBIDDEN = Pattern.compile("[\\r\\n<>@#{}\\[\\]`|]|https?:|www\\.");

	private CommentaryValidator() {
	}

	static String surname(String name) {
		int dot = name.indexOf(". ");
		return dot >= 0 ? name.substring(dot + 2) : name;
	}

	/** Strips quotes the model may wrap around its line; empty if the line fails any check. */
	public static Optional<String> validate(String raw, Ball b) {
		if (raw == null) {
			return Optional.empty();
		}
		String line = raw.strip();
		if (line.length() >= 2 && (line.startsWith("\"") && line.endsWith("\"") || line.startsWith("'") && line.endsWith("'"))) {
			line = line.substring(1, line.length() - 1).strip();
		}
		if (line.length() < 8 || line.length() > MAX_LENGTH || FORBIDDEN.matcher(line).find()) {
			return Optional.empty();
		}
		if (!onlyAllowedNumbers(line, b) || !onlyAllowedNames(line, b) || !truthful(line, b)) {
			return Optional.empty();
		}
		return Optional.of(line);
	}

	private static boolean onlyAllowedNumbers(String line, Ball b) {
		Set<Integer> allowed = new HashSet<>(List.of(b.runsBat(), b.extraRuns(), b.totalRuns()));
		Matcher d = DIGITS.matcher(line);
		while (d.find()) {
			if (d.group().length() > 3 || !allowed.contains(Integer.parseInt(d.group()))) {
				return false;
			}
		}
		Matcher w = WORD.matcher(line);
		while (w.find()) {
			Integer n = NUMBER_WORDS.get(w.group().toLowerCase(Locale.ROOT));
			if (n != null && !allowed.contains(n)) {
				return false;
			}
		}
		return true;
	}

	private static boolean onlyAllowedNames(String line, Ball b) {
		Set<String> allowedSurnames = new HashSet<>();
		for (String name : new String[] { b.batter(), b.bowler(), b.playerOut(), b.fielder() }) {
			if (name != null) {
				allowedSurnames.add(surname(name));
			}
		}
		// Case-sensitive on purpose: surnames such as More or Oak are also English words.
		Set<String> words = new HashSet<>();
		Matcher w = WORD.matcher(line);
		while (w.find()) {
			words.add(w.group());
		}
		for (String player : Squads.allPlayers()) {
			String s = surname(player);
			if (!allowedSurnames.contains(s) && words.contains(s)) {
				return false;
			}
		}
		for (Team t : Squads.all()) {
			for (String part : t.name().split(" ")) {
				if (words.contains(part) && !isCommonWord(part)) {
					return false;
				}
			}
			if (words.contains(t.shortName())) {
				return false;
			}
		}
		return true;
	}

	private static final List<String> COMMON = List.of("River", "Valley", "Summit", "Desert", "Harbour", "Coastal",
			"Highland", "Monsoon");

	/** The first word of a team name is an ordinary word; the nickname is not. */
	private static boolean isCommonWord(String part) {
		return COMMON.contains(part);
	}

	private static boolean truthful(String line, Ball b) {
		if (b.isWicket()) {
			return WICKET_WORDS.matcher(line).find();
		}
		if (WICKET_CLAIM.matcher(line).find()) {
			return false;
		}
		if (!b.isBoundary() && BOUNDARY_CLAIM.matcher(line).find()) {
			return false;
		}
		boolean freeHitTalk = line.toLowerCase(Locale.ROOT).contains("free hit");
		return !freeHitTalk || b.freeHit() || "noball".equals(b.extraType());
	}

}
