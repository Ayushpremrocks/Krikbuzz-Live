package com.krikbuzz.ask;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.krikbuzz.common.ApiException;
import com.krikbuzz.common.RetryAfter;
import com.krikbuzz.common.SlidingWindowLimiter;
import com.krikbuzz.match.Ball;
import com.krikbuzz.match.MatchQueryService;
import com.krikbuzz.match.MatchState;

/**
 * Ask, in order: the match exists (404), the question is 1-300 characters (400), the caller's
 * IP is under 10 per minute (429). Then the LLM picks a typed tool (or, with no LLM, the keyword
 * router does), and the answer is written from a template over the current edition.
 */
@Service
public class AskService {

	public static final int MAX_LENGTH = 300;
	public static final int LIMIT = 10;
	public static final long WINDOW_MS = 60_000;

	public record Answer(String answer, String tool, String source) {
	}

	public static class RateLimited extends ApiException implements RetryAfter {

		private final long seconds;

		RateLimited(long retryMs) {
			super(HttpStatus.TOO_MANY_REQUESTS, "rate_limited",
					"Too many questions: at most " + LIMIT + " a minute. Try again shortly.");
			this.seconds = Math.max(1, (retryMs + 999) / 1000);
		}

		@Override
		public long retryAfterSeconds() {
			return seconds;
		}
	}

	private final MatchQueryService matches;
	private final LlmAskRouter llm;
	private final SlidingWindowLimiter limiter;

	public AskService(MatchQueryService matches, LlmAskRouter llm, SlidingWindowLimiter limiter) {
		this.matches = matches;
		this.llm = llm;
		this.limiter = limiter;
	}

	static String clean(String q) {
		return q == null ? "" : q.replaceAll("[\\p{Cc}\\u2028\\u2029]", " ").strip();
	}

	public Answer ask(String matchId, String rawQuestion, String clientIp) {
		if (!matches.exists(matchId)) {
			throw ApiException.notFound("Unknown match.");
		}
		String question = clean(rawQuestion);
		int length = question.codePointCount(0, question.length());
		if (length < 1 || length > MAX_LENGTH) {
			throw ApiException.badRequest("question: must be 1 to " + MAX_LENGTH + " characters after trimming");
		}
		long retry = limiter.tryAcquire("krikbuzz:ask:rate:" + clientIp, LIMIT, WINDOW_MS);
		if (retry > 0) {
			throw new RateLimited(retry);
		}
		MatchQueryService.Snapshot snap = matches.snapshot(matchId).orElseThrow();
		MatchState state = snap.state();
		List<Ball> balls = snap.balls();

		AskQuery query;
		String source;
		var routed = llm.route(question);
		if (routed.isPresent()) {
			query = routed.get().query();
			source = routed.get().provider();
		}
		else {
			query = KeywordRouter.route(question, state == null ? null : state.setup());
			source = "keywords";
		}
		return new Answer(AskAnswers.answer(query, state, balls), query.tool().wireName(), source);
	}

}
