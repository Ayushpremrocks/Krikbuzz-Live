package com.krikbuzz.ai;

import java.time.Duration;
import java.util.List;

/**
 * One model call. {@code user} holds untrusted text already wrapped in delimiters by the caller;
 * the system prompt says it is data. With tools, the model must call exactly one of them.
 */
public record LlmRequest(Purpose purpose, String system, String user, List<ToolSpec> tools, int maxTokens,
		double temperature, Duration timeout) {

	public enum Purpose {
		/** Best effort, uses only the unreserved share of the quota. */
		COMMENTARY,
		ASK,
		MODERATION,
		/** G2 innings summary: two per edition, so it may use the reserved share. */
		SUMMARY;

		public boolean priority() {
			return this != COMMENTARY;
		}
	}

	public LlmRequest {
		tools = tools == null ? List.of() : List.copyOf(tools);
	}

	public boolean wantsTool() {
		return !tools.isEmpty();
	}

}
