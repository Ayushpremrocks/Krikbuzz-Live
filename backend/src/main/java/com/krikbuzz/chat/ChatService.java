package com.krikbuzz.chat;

import java.time.Clock;
import java.time.Instant;
import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.krikbuzz.common.ApiException;
import com.krikbuzz.common.RetryAfter;
import com.krikbuzz.match.MatchPublisher;
import com.krikbuzz.match.MatchQueryService;
import com.krikbuzz.moderation.ModerationService;

import tools.jackson.databind.json.JsonMapper;

/**
 * Posting a chat message, with the contract's checks in its order: (auth, done by security)
 * length, rate limit, moderation, then save and publish. A message that fails moderation still
 * counted toward the rate limit.
 */
@Service
public class ChatService {

	public static final int MAX_LENGTH = 280;

	/** Raised for 429; carries how long to wait. */
	public static class RateLimited extends ApiException implements RetryAfter {

		private final long retryAfterSeconds;

		RateLimited(long retryAfterMs) {
			super(HttpStatus.TOO_MANY_REQUESTS, "rate_limited", "Slow down: at most " + ChatRateLimiter.LIMIT
					+ " messages every " + ChatRateLimiter.WINDOW_MS / 1000 + " seconds.");
			this.retryAfterSeconds = Math.max(1, (retryAfterMs + 999) / 1000);
		}

		@Override
		public long retryAfterSeconds() {
			return retryAfterSeconds;
		}
	}

	private final ChatRepository repo;
	private final ChatRateLimiter limiter;
	private final ModerationService moderation;
	private final MatchPublisher publisher;
	private final MatchQueryService matches;
	private final JsonMapper json;
	private final Clock clock;

	public ChatService(ChatRepository repo, ChatRateLimiter limiter, ModerationService moderation,
			MatchPublisher publisher, MatchQueryService matches, JsonMapper json, Clock clock) {
		this.repo = repo;
		this.limiter = limiter;
		this.moderation = moderation;
		this.publisher = publisher;
		this.matches = matches;
		this.json = json;
		this.clock = clock;
	}

	/** Control characters out (newlines become spaces), outer whitespace trimmed. */
	static String clean(String text) {
		if (text == null) {
			return "";
		}
		return text.replaceAll("[\\p{Cc}\\u2028\\u2029]", " ").strip();
	}

	public ChatRepository.Message post(String matchId, long userId, String userName, String rawText) {
		if (!matches.exists(matchId)) {
			throw ApiException.notFound("Unknown match.");
		}
		String text = clean(rawText);
		int length = text.codePointCount(0, text.length());
		if (length < 1 || length > MAX_LENGTH) {
			throw ApiException.badRequest("text: must be 1 to " + MAX_LENGTH + " characters after trimming");
		}
		long retryMs = limiter.tryAcquire(matchId, userId);
		if (retryMs > 0) {
			throw new RateLimited(retryMs);
		}
		if (moderation.check(text).blocked()) {
			throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "moderation_blocked",
					"This message breaks the chat rules (abuse, slurs or threats). Keep it about the cricket.");
		}
		Instant now = clock.instant();
		long id = repo.insert(matchId, userId, text, now);
		ChatRepository.Message msg = new ChatRepository.Message(id, userId, userName, text, now);
		publisher.publish(matchId, wire(msg));
		return msg;
	}

	public List<ChatRepository.Message> recent(String matchId, int limit) {
		if (!matches.exists(matchId)) {
			throw ApiException.notFound("Unknown match.");
		}
		return repo.recent(matchId, limit);
	}

	private String wire(ChatRepository.Message m) {
		var n = json.createObjectNode().put("type", "chat").put("id", m.id());
		n.putObject("user").put("id", m.userId()).put("name", m.userName());
		n.put("text", m.text()).put("createdAt", m.createdAt().toString());
		return json.writeValueAsString(n);
	}

}
