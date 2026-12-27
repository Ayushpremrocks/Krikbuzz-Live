package com.krikbuzz.ask;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import com.krikbuzz.match.EditionSetup;

/**
 * Resolves a name as a fan typed it ("kale", "A Kale", "Kale's", "kalle") to a player in this
 * edition's two squads. Surnames are unique across the league, so a surname is enough. One typo
 * is forgiven on surnames of 5+ letters (two on 8+).
 */
public final class PlayerNames {

	private PlayerNames() {
	}

	static String norm(String s) {
		String n = Normalizer.normalize(s, Normalizer.Form.NFKD).replaceAll("\\p{M}", "");
		return n.toLowerCase(Locale.ROOT).replaceAll("'s\\b", "").replaceAll("[^a-z ]", " ").replaceAll("\\s+", " ").strip();
	}

	static String surname(String fullName) {
		int dot = fullName.indexOf(". ");
		return dot >= 0 ? fullName.substring(dot + 2) : fullName;
	}

	public static List<String> players(EditionSetup setup) {
		List<String> all = new ArrayList<>(setup.home().players());
		all.addAll(setup.away().players());
		return all;
	}

	/** Surnames that are also everyday English or Hindi words: never matched inside a question. */
	private static final java.util.Set<String> COMMON_WORDS = java.util.Set.of("more", "oak", "jog", "lal", "kale", "pai",
			"bhat", "sen", "toor", "lobo");

	/** The squad player a name argument refers to, exactly or with a small typo. */
	public static Optional<String> resolve(String raw, EditionSetup setup) {
		return find(raw, setup, false);
	}

	/**
	 * A squad player mentioned anywhere in a whole question (keyword router). Stricter than
	 * {@link #resolve}: common words never count, and typos are forgiven only in 6+ letter words,
	 * so "have" is not Bhave and "ready" is not Reddy.
	 */
	public static Optional<String> mentioned(String question, EditionSetup setup) {
		return find(question, setup, true);
	}

	private static Optional<String> find(String raw, EditionSetup setup, boolean inSentence) {
		if (raw == null || setup == null) {
			return Optional.empty();
		}
		String q = norm(raw);
		if (q.isEmpty()) {
			return Optional.empty();
		}
		String[] tokens = q.split(" ");
		for (String p : players(setup)) {
			String sn = norm(surname(p));
			if (inSentence && COMMON_WORDS.contains(sn)) {
				continue;
			}
			for (String t : tokens) {
				if (t.equals(sn)) {
					return Optional.of(p);
				}
			}
		}
		int minFuzzy = inSentence ? 6 : 5;
		String best = null;
		int bestDistance = Integer.MAX_VALUE;
		for (String p : players(setup)) {
			String sn = norm(surname(p));
			int allowed = sn.length() >= 8 ? 2 : sn.length() >= minFuzzy ? 1 : 0;
			for (String t : tokens) {
				if (allowed == 0 || t.length() < minFuzzy || Math.abs(t.length() - sn.length()) > allowed) {
					continue;
				}
				int d = distance(t, sn);
				if (d <= allowed && d < bestDistance) {
					best = p;
					bestDistance = d;
				}
			}
		}
		return Optional.ofNullable(best);
	}

	static int distance(String a, String b) {
		int[] prev = new int[b.length() + 1];
		int[] cur = new int[b.length() + 1];
		for (int j = 0; j <= b.length(); j++) {
			prev[j] = j;
		}
		for (int i = 1; i <= a.length(); i++) {
			cur[0] = i;
			for (int j = 1; j <= b.length(); j++) {
				int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
				cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
			}
			int[] t = prev;
			prev = cur;
			cur = t;
		}
		return prev[b.length()];
	}

}
