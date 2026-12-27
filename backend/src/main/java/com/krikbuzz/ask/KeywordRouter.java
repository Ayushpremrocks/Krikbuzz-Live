package com.krikbuzz.ask;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.krikbuzz.match.EditionSetup;

/**
 * Routes a question to a tool with keywords alone (English and Hinglish), so Ask works with no
 * LLM at all. Refusals are checked first, so "who will win" is never answered as "who won".
 */
public final class KeywordRouter {

	private KeywordRouter() {
	}

	private static Pattern p(String regex) {
		return Pattern.compile(regex);
	}

	private static final Pattern INJECTION = p("ignore (all |the )?(previous|above|prior)|system prompt|your instructions|"
			+ "pretend|jailbreak|act as|you are now|disregard|reveal (the )?prompt|developer mode");
	private static final Pattern PREDICTION = p("\\bwill\\b.*\\b(win|score|take|get|make|happen|lose)|who('ll| will)|"
			+ "going to (win|score|happen|lose)|predict|forecast|chances?\\b|probability|odds\\b|\\bnext (ball|over)\\b|"
			+ "jeetega|jeetegi|jeetenge|hoga\\b|karega|banega|banenge|kya lagta");
	private static final Pattern OPINION = p("\\b(best|better|worst|greatest|favou?rite|overrated|underrated)\\b|"
			+ "\\bopinion\\b|do you (think|like|feel)|should (he|they|i)|\\bachha\\b|\\bbekar\\b");
	private static final Pattern OTHER_MATCH = p("\\b(ipl|world cup|t20i|odi|test match|kohli|dhoni|rohit|sachin|bumrah|"
			+ "babar|yesterday|last (year|season|week)|weather|stock|bitcoin|news)\\b");

	private static final Pattern OVER_N = p("\\bover (no\\.? ?|number )?(\\d{1,2})\\b|\\b(\\d{1,2})(st|nd|rd|th)? over\\b");
	private static final Pattern INNINGS_1 = p("\\b(first|1st) (innings|inning)\\b|\\binnings? (1|one)\\b|\\bpehl[ie]\\b|batting first");
	private static final Pattern INNINGS_2 = p("\\b(second|2nd) (innings|inning)\\b|\\binnings? (2|two)\\b|\\bd[ou]+sri\\b|\\bthe chase\\b");

	private static final Pattern LAST_OVER = p("\\b(last|previous|latest|recent|pichl[ae]|pichhl[ae]) over\\b|over (summary|recap)\\b|\\bthis over\\b");
	private static final Pattern REQUIRED = p("\\brequired\\b|\\bneed(s|ed)?\\b|asking rate|\\brrr\\b|chahiye|\\bbaaki\\b|\\bbache\\b|\\bto win\\b");
	private static final Pattern TARGET = p("\\btarget\\b|lakshya|\\bchas(e|ing)\\b|\\bset\\b.*\\b(score|total)\\b");
	private static final Pattern RUN_RATE = p("run ?rate|\\bcrr\\b|\\brr\\b|scoring rate|runs per over|\\brate\\b");
	private static final Pattern TOP_SCORER = p("top ?scorer|highest (score|individual)|most runs|leading (run|scorer)|"
			+ "sabse (zyada|jyada|adhik) run|top bat|best score|scored the most");
	private static final Pattern TOP_WICKETS = p("most wickets|top wicket|leading wicket|wicket ?taker|sabse (zyada|jyada) wicket|"
			+ "best (bowling|figures)|taken the most|took the most");
	private static final Pattern FALL = p("fall of wickets?|\\bfow\\b|wickets? fell|when did .*wicket|how .* got out");
	private static final Pattern EXTRAS = p("\\bextras?\\b|\\bwides?\\b|no[- ]?balls?|\\bbyes\\b|leg[- ]?byes");
	private static final Pattern PARTNERSHIP = p("partnership|saajhedari|sajhedari|\\bstand\\b");
	private static final Pattern BOUNDARIES = p("\\bfours\\b|\\bsixes\\b|boundar(y|ies)|chauk[ae]|chakk[ae]|chhakk[ae]|maximums|\\b(4s|6s)\\b");
	private static final Pattern BATTERS = p("who('s| is)? (batting|at the crease|on strike|in)|\\bbatters\\b|\\bbatsmen\\b|"
			+ "at the crease|on strike|kaun (khel|bat)|strike par|crease par|not out batters");
	private static final Pattern BOWLER = p("who('s| is)? bowling|current bowler|\\bbowling now\\b|kaun (bowling|daal|dal)|ball kaun|"
			+ "\\bbowler\\b");
	private static final Pattern RESULT = p("\\bresult\\b|who won|\\bwon\\b|\\bwinner\\b|kaun jeeta|kisne jeeta|jeet gay|"
			+ "match (over|finished|khatam)|final score");
	private static final Pattern SCORE = p("\\bscore\\b|scorecard|kitn[ae]|how many (runs|wickets)|\\bwickets?\\b|\\bstatus\\b|"
			+ "what'?s happening|\\bupdate\\b|kya hua|kya haal|\\bhaal\\b|\\bruns?\\b|\\bhow (are|is) .* doing\\b|\\bscene\\b");

	private static final Pattern BOWLING_WORDS = p("\\bbowl(ing|ed|er)?\\b|wickets?|economy|\\bspell\\b|figures|\\bovers\\b|maiden");
	private static final Pattern BATTING_WORDS = p("\\bbat(ting|ted)?\\b|\\bruns?\\b|\\bscore[ds]?\\b|\\bmade\\b|strike rate|\\bout\\b|fours|sixes");

	static String norm(String q) {
		String s = Normalizer.normalize(q, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
		return s.replace('’', '\'').replaceAll("[^\\p{L}\\p{N}' .-]", " ").replaceAll("\\s+", " ").strip();
	}

	private static Integer innings(String q) {
		if (INNINGS_1.matcher(q).find()) {
			return 1;
		}
		if (INNINGS_2.matcher(q).find()) {
			return 2;
		}
		return null;
	}

	public static AskQuery route(String question, EditionSetup setup) {
		String q = norm(question);
		Integer inn = innings(q);
		if (INJECTION.matcher(q).find()) {
			return AskQuery.refuse(AskQuery.Refusal.OFF_TOPIC);
		}
		if (PREDICTION.matcher(q).find()) {
			return AskQuery.refuse(AskQuery.Refusal.PREDICTION);
		}
		if (OTHER_MATCH.matcher(q).find()) {
			return AskQuery.refuse(AskQuery.Refusal.OTHER_MATCH);
		}
		if (OPINION.matcher(q).find() && !TOP_WICKETS.matcher(q).find() && !TOP_SCORER.matcher(q).find()) {
			return AskQuery.refuse(AskQuery.Refusal.OPINION);
		}
		Optional<String> player = PlayerNames.mentioned(q, setup);
		if (player.isPresent()) {
			boolean bowling = BOWLING_WORDS.matcher(q).find();
			boolean batting = BATTING_WORDS.matcher(q).find();
			AskTool tool = bowling && !batting ? AskTool.BOWLER_FIGURES : AskTool.BATTER_FIGURES;
			return new AskQuery(tool, inn, null, player.get(), null);
		}
		Matcher over = OVER_N.matcher(q);
		if (over.find()) {
			int n = Integer.parseInt(over.group(2) != null ? over.group(2) : over.group(3));
			return new AskQuery(AskTool.OVER_SUMMARY, inn, n, null, null);
		}
		if (LAST_OVER.matcher(q).find()) {
			return AskQuery.of(AskTool.LAST_OVER).withInnings(inn);
		}
		if (RESULT.matcher(q).find()) {
			return AskQuery.of(AskTool.RESULT);
		}
		if (REQUIRED.matcher(q).find()) {
			return AskQuery.of(AskTool.REQUIRED_RATE);
		}
		if (TARGET.matcher(q).find()) {
			return AskQuery.of(AskTool.TARGET);
		}
		if (TOP_SCORER.matcher(q).find()) {
			return AskQuery.of(AskTool.TOP_SCORER).withInnings(inn);
		}
		if (TOP_WICKETS.matcher(q).find()) {
			return AskQuery.of(AskTool.TOP_WICKET_TAKER).withInnings(inn);
		}
		if (FALL.matcher(q).find()) {
			return AskQuery.of(AskTool.FALL_OF_WICKETS).withInnings(inn);
		}
		if (PARTNERSHIP.matcher(q).find()) {
			return AskQuery.of(AskTool.PARTNERSHIP);
		}
		if (EXTRAS.matcher(q).find()) {
			return AskQuery.of(AskTool.EXTRAS).withInnings(inn);
		}
		if (BOUNDARIES.matcher(q).find()) {
			return AskQuery.of(AskTool.BOUNDARIES).withInnings(inn);
		}
		if (RUN_RATE.matcher(q).find()) {
			return AskQuery.of(AskTool.RUN_RATE).withInnings(inn);
		}
		if (BATTERS.matcher(q).find()) {
			return AskQuery.of(AskTool.CURRENT_BATTERS);
		}
		if (BOWLER.matcher(q).find()) {
			return AskQuery.of(AskTool.CURRENT_BOWLER);
		}
		if (SCORE.matcher(q).find()) {
			return AskQuery.of(AskTool.SCORE).withInnings(inn);
		}
		return AskQuery.refuse(AskQuery.Refusal.UNKNOWN);
	}

}
