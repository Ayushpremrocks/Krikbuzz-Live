package com.krikbuzz.ai;

import tools.jackson.databind.JsonNode;

/** What a provider returned: either text or one tool call (args as a JSON object). */
public record LlmResponse(String provider, String text, ToolCall toolCall) {

	public record ToolCall(String name, JsonNode args) {
	}

}
