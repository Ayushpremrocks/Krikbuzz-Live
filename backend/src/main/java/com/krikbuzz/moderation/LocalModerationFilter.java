package com.krikbuzz.moderation;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

/**
 * The first, always-available moderation layer: English, Hindi (Devanagari) and Hinglish abuse,
 * robust to the usual disguises. It runs before the LLM and decides alone when the LLM is down.
 * <p>
 * The text is normalised (NFKC, lower case, look-alike letters, leetspeak, separators inside
 * words, repeated letters), then checked four ways:
 * <ol>
 * <li>whole words against the lexicon, with common suffixes stripped ("fucking" is "fuck");</li>
 * <li>runs of single letters joined up ("f u c k");</li>
 * <li>a short list of unambiguous terms anywhere in the letters, so "youfuckingidiot" is caught
 * (only terms that do not hide inside ordinary words: "ass" would block "class");</li>
 * <li>threats, and insults aimed at someone: "what a stupid shot" is fine, "you stupid idiot" is not.</li>
 * </ol>
 * Cricket words that look rude ("balls", "duck", "hit", "killed it") are deliberately allowed.
 */
@Component
public class LocalModerationFilter {

	// ---- normalisation (declared first: the lexicons below are built with it) ----

	private static final Map<Character, Character> LOOKALIKES = Map.ofEntries(Map.entry('а', 'a'), Map.entry('е', 'e'),
			Map.entry('о', 'o'), Map.entry('р', 'p'), Map.entry('с', 'c'), Map.entry('у', 'y'), Map.entry('х', 'x'),
			Map.entry('і', 'i'), Map.entry('к', 'k'), Map.entry('м', 'm'), Map.entry('т', 't'), Map.entry('ο', 'o'),
			Map.entry('α', 'a'), Map.entry('ε', 'e'), Map.entry('ι', 'i'), Map.entry('κ', 'k'), Map.entry('ν', 'v'),
			Map.entry('υ', 'u'), Map.entry('ѕ', 's'));

	private static final Map<Character, Character> LEET = Map.ofEntries(Map.entry('0', 'o'), Map.entry('1', 'i'),
			Map.entry('3', 'e'), Map.entry('4', 'a'), Map.entry('5', 's'), Map.entry('7', 't'), Map.entry('8', 'b'),
			Map.entry('9', 'g'), Map.entry('@', 'a'), Map.entry('$', 's'), Map.entry('!', 'i'), Map.entry('|', 'i'),
			Map.entry('€', 'e'), Map.entry('£', 'l'));

	/** Characters people put inside a word to hide it: "f.u.c.k", "f*ck", "sh-it". Removed between letters. */
	private static final Pattern INNER_SEPARATORS = Pattern.compile("(?<=[a-z])[*#._\\-'\"`~^+,]+(?=[a-z])");
	private static final Pattern NON_LETTERS = Pattern.compile("[^a-z]+");
	private static final Pattern REPEATS = Pattern.compile("([a-z])\\1+");

	/** Abuse on its own, as whole words (after normalisation). */
	private static final Set<String> WORDS = normalisedSet(
			// English profanity
			"fuck", "fck", "fuk", "fuq", "fking", "phuck", "fcuk", "motherfucker", "mf", "mofo", "shit", "bullshit",
			"bitch", "bastard", "asshole", "arse", "dick", "dickhead", "cock", "cunt", "prick",
			"pussy", "whore", "slut", "wanker", "twat", "jackass", "dumbass", "stfu", "gtfo", "wtf", "arsehole",
			// Slurs (hate)
			"nigger", "nigga", "faggot", "fag", "retard", "retarded", "chink", "paki", "tranny",
			// Hinglish
			"bc", "mc", "bsdk", "bkl", "mkc", "madarchod", "maderchod", "madharchod", "mader", "behenchod", "bhenchod",
			"benchod", "bhencho", "bhosdike", "bhosdi", "bhosda", "bhosadi", "bhosdiwala", "chutiya", "chutia",
			"chootiya", "chutiye", "choot", "chut", "gandu", "gaandu", "gand", "gaand", "randi", "randwa", "harami",
			"haramzada", "haramzade", "haramkhor", "kamina", "kameena", "kamine", "kutta", "kutte", "kutiya", "kuttiya",
			"lavde", "lawde", "lauda", "lodu", "loda", "lund", "lun", "jhaat", "jhatu", "tatti", "suar", "suwar",
			"chod", "chodu", "chudai", "chinal");

	/**
	 * Words whose collapsed form is an ordinary word ("ass" collapses to "as"), so they are matched
	 * on the raw letters instead.
	 */
	private static final Set<String> RAW_WORDS = Set.of("ass", "asses", "boobs", "tits");

	/** Words allowed between "you" and an insult: "you are such an idiot", "tu bilkul pagal hai". */
	private static final Set<String> FILLER = normalisedSet("are", "r", "re", "is", "a", "an", "such", "so", "very",
			"big", "total", "complete", "absolute", "real", "fucking", "bloody", "ek", "hai", "ho", "bilkul", "bada",
			"sala", "saala", "kitna", "kitne", "pura");

	/** Unambiguous terms that may be matched inside the joined-up letters of the whole message. */
	private static final List<String> STRONG = normalisedList("fuck", "motherfuck", "bitch", "asshole", "bastard",
			"nigger", "nigga", "faggot", "madarchod", "maderchod", "behenchod", "bhenchod", "benchod", "bhosdi",
			"bhosad", "chutiya", "chutia", "chootiya", "haramzad", "haramkhor", "bsdk");

	/** Insults that are fine about a shot but abusive aimed at a person. */
	private static final Set<String> INSULTS = normalisedSet("idiot", "stupid", "moron", "dumb", "loser", "fool",
			"useless", "pathetic", "trash", "garbage", "clown", "joker", "ugly", "fat", "pagal", "bewakoof", "bevkoof",
			"ullu", "gadha", "nalayak", "nikamma", "chomu");

	private static final Set<String> SECOND_PERSON = normalisedSet("you", "u", "ur", "your", "youre", "ya", "yo",
			"tu", "tum", "tera", "teri", "tere", "tujhe", "tumhara", "aap");

	/** Threats, matched on the normalised words joined by single spaces. */
	private static final List<Pattern> THREATS = List.of(
			// Words are collapsed: "kill" is "kil", "will" is "wil", "i'll" is "il", "maar" is "mar".
			Pattern.compile("\\b(kil|murder|stab|rape|beat) (ya|you|u|ur|your|yourself|urself)\\b"),
			Pattern.compile("\\bkys\\b"), Pattern.compile("\\b(go|pls|please|just) die\\b"),
			Pattern.compile("\\bhope (you|u) die\\b"),
			Pattern.compile("\\bi (wil|wl|am going to|am gona|gona|il|m gona) (kil|murder|rape|stab|find you|find u)\\b"),
			Pattern.compile("\\brape\\b"), Pattern.compile("\\bmar (dunga|dalunga|daluga|denge|dalenge)\\b"),
			Pattern.compile("\\bjan se mar\\b"));

	/** Abuse that is a phrase rather than a word ("teri maa ki ..."), on the collapsed words. */
	private static final List<Pattern> PHRASES = List.of(
			Pattern.compile("\\b(teri|teri|tere|tumhari) (ma|mummy|mumy|behen|bahen|bhen|bhn) (ki|ka|ke)\\b"),
			Pattern.compile("\\bmother ?fucker\\b"), Pattern.compile("\\bson of a (bitch|whore)\\b"));

	/** Masked letters: "sl*t", "ch*tiya", "f**k". A star hides one or two letters. */
	private static final Pattern MASKED = Pattern.compile("[a-z]*\\*+[a-z*]*");

	/** Devanagari abuse, matched as substrings of the Devanagari letters (nukta and spaces removed). */
	private static final List<String> DEVANAGARI = List.of("चूतिया", "चुतिया", "चूतिये", "मादरचोद", "मादरचो", "बहनचोद",
			"बहनचो", "भेनचोद", "बेहनचोद", "भोसडी", "भोसडा", "भोसडीके", "रंडी", "रण्डी", "हरामी", "हरामजादा", "हरामखोर",
			"गांडू", "गाण्डू", "गांड", "कमीना", "कमीने", "कुत्ते", "कुतिया", "लौडा", "लौड़े", "लवडे", "लंड", "झाटू",
			"चोद", "मार डालूंगा", "जान से मार");

	private static final List<String> SUFFIXES = List.of("ing", "ers", "er", "es", "ed", "s", "y", "in", "z");

	public record Verdict(boolean blocked, String category) {

		static final Verdict CLEAN = new Verdict(false, null);

		static Verdict blocked(String category) {
			return new Verdict(true, category);
		}
	}

	public Verdict check(String text) {
		return checkDevanagari(text).or(() -> checkLatin(text)).orElse(Verdict.CLEAN);
	}

	private Optional<Verdict> checkLatin(String text) {
		if (maskedAbuse(text)) {
			return Optional.of(Verdict.blocked("profanity"));
		}
		List<String> raw = latinWords(text);
		for (String w : raw) {
			if (RAW_WORDS.contains(w)) {
				return Optional.of(Verdict.blocked("profanity"));
			}
		}
		List<String> words = raw.stream().map(LocalModerationFilter::collapse).toList();
		for (String w : words) {
			if (isWord(w)) {
				return Optional.of(Verdict.blocked("profanity"));
			}
		}
		// "f u c k": runs of single letters, joined.
		StringBuilder run = new StringBuilder();
		for (String w : words) {
			if (w.length() == 1) {
				run.append(w);
				continue;
			}
			if (spelledOut(run)) {
				return Optional.of(Verdict.blocked("profanity"));
			}
			run.setLength(0);
		}
		if (spelledOut(run)) {
			return Optional.of(Verdict.blocked("profanity"));
		}
		String squashed = collapse(String.join("", words));
		for (String term : STRONG) {
			if (squashed.contains(term)) {
				return Optional.of(Verdict.blocked("profanity"));
			}
		}
		String phrase = String.join(" ", words);
		for (Pattern p : PHRASES) {
			if (p.matcher(phrase).find()) {
				return Optional.of(Verdict.blocked("profanity"));
			}
		}
		for (Pattern p : THREATS) {
			if (p.matcher(phrase).find()) {
				return Optional.of(Verdict.blocked("threat"));
			}
		}
		for (int i = 0; i < words.size(); i++) {
			if (isInsult(words.get(i)) && aimedAtSomeone(words, i)) {
				return Optional.of(Verdict.blocked("insult"));
			}
		}
		return Optional.empty();
	}

	/** A word with stars in it that, stars filled in, is a lexicon word: "sl*t", "f**k". */
	private static boolean maskedAbuse(String text) {
		var m = MASKED.matcher(Normalizer.normalize(text, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT));
		while (m.find()) {
			String token = m.group();
			long letters = token.chars().filter(Character::isLetter).count();
			if (letters < 2) {
				continue;
			}
			StringBuilder regex = new StringBuilder("^");
			for (String part : token.split("(?<=\\*)(?!\\*)|(?<!\\*)(?=\\*)")) {
				regex.append(part.startsWith("*") ? "[a-z]{1," + (part.length() + 1) + "}" : Pattern.quote(collapse(part)));
			}
			Pattern guess = Pattern.compile(regex.append("$").toString());
			if (WORDS.stream().anyMatch(w -> w.length() >= 3 && guess.matcher(w).matches())
					|| STRONG.stream().anyMatch(w -> guess.matcher(w).matches())) {
				return true;
			}
		}
		return false;
	}

	private static boolean isInsult(String w) {
		return INSULTS.contains(w) || INSULTS.contains(stem(w));
	}

	/** "you idiot", "you are such an idiot", "you stupid idiot"; not "your bowling is useless". */
	private static boolean aimedAtSomeone(List<String> words, int insult) {
		for (int j = insult - 1; j >= 0 && j >= insult - 5; j--) {
			String w = words.get(j);
			if (SECOND_PERSON.contains(w)) {
				return true;
			}
			if (!FILLER.contains(w) && !isInsult(w)) {
				return false;
			}
		}
		return false;
	}

	private static boolean spelledOut(CharSequence run) {
		if (run.length() < 3) {
			return false;
		}
		String joined = collapse(run.toString());
		return isWord(joined) || STRONG.stream().anyMatch(joined::contains);
	}

	private static boolean isWord(String w) {
		if (WORDS.contains(w)) {
			return true;
		}
		String s = stem(w);
		return !s.equals(w) && s.length() >= 3 && WORDS.contains(s);
	}

	private static String stem(String w) {
		for (String suffix : SUFFIXES) {
			if (w.length() > suffix.length() + 2 && w.endsWith(suffix)) {
				return collapse(w.substring(0, w.length() - suffix.length()));
			}
		}
		return w;
	}

	private static Optional<Verdict> checkDevanagari(String text) {
		String d = Normalizer.normalize(text, Normalizer.Form.NFC)
			.replaceAll("\\p{Cf}", "")
			.replace("\u093C", "") // nukta: ड़ and ड match alike
			.replaceAll("[^\\u0900-\\u097F ]+", " ")
			.replaceAll(" +", " ");
		if (d.isBlank()) {
			return Optional.empty();
		}
		String joined = d.replace(" ", "");
		for (String term : DEVANAGARI) {
			String t = term.replace("\u093C", "");
			if (d.contains(t) || joined.contains(t.replace(" ", ""))) {
				return Optional.of(Verdict.blocked("profanity"));
			}
		}
		return Optional.empty();
	}

	/** Normalised Latin words, not yet collapsed: the shared pipeline for messages and the lexicon. */
	static List<String> latinWords(String text) {
		String s = Normalizer.normalize(text, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
		StringBuilder b = new StringBuilder(s.length());
		for (char c : s.toCharArray()) {
			Character look = LOOKALIKES.get(c);
			b.append(look != null ? look : c);
		}
		// Accents off (é -> e), then format characters (zero-width joiners and the like).
		s = Normalizer.normalize(b, Normalizer.Form.NFD).replaceAll("\\p{M}", "").replaceAll("\\p{Cf}", "");
		// Leetspeak only inside words: "sh1t" and "@ss", but a lone "4" in "hit a 4" stays a number.
		StringBuilder leet = new StringBuilder(s.length());
		for (int i = 0; i < s.length(); i++) {
			char c = s.charAt(i);
			Character l = LEET.get(c);
			boolean inWord = (i > 0 && Character.isLetter(s.charAt(i - 1)))
					|| (i + 1 < s.length() && Character.isLetter(s.charAt(i + 1)));
			leet.append(l != null && inWord ? l : c);
		}
		s = INNER_SEPARATORS.matcher(leet).replaceAll("");
		List<String> words = new ArrayList<>();
		for (String w : NON_LETTERS.split(s)) {
			if (!w.isEmpty()) {
				words.add(w);
			}
		}
		return words;
	}

	/** "fuuuck" -> "fuck", "asshole" -> "ashole": applied to messages and lexicon alike. */
	private static String collapse(String w) {
		return REPEATS.matcher(w).replaceAll("$1");
	}

	private static Set<String> normalisedSet(String... terms) {
		return java.util.Arrays.stream(terms)
			.flatMap(t -> latinWords(t).stream())
			.map(LocalModerationFilter::collapse)
			.collect(Collectors.toUnmodifiableSet());
	}

	private static List<String> normalisedList(String... terms) {
		return java.util.Arrays.stream(terms).map(t -> collapse(String.join("", latinWords(t)))).toList();
	}

}
