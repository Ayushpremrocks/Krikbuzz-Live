package com.krikbuzz.ai;

import java.time.Duration;
import java.util.Map;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Groq's OpenAI-compatible {@code /chat/completions}. With tools, {@code tool_choice: required}
 * asks for a tool call; Groq validates rather than forces it, so an answer without one is a
 * failure here and the caller falls back.
 * <p>
 * Reasoning models (gpt-oss) spend completion tokens on reasoning before answering, and those
 * count toward {@code max_completion_tokens} (measured: 3 to 190 at effort {@code low}). With a
 * reasoning effort set, the call asks for that effort, omits the reasoning text and adds
 * {@link #REASONING_HEADROOM} tokens, so the answer's own budget stays what the caller asked.
 */
@Component
@Order(2)
public class GroqProvider implements LlmProvider {

	static final int REASONING_HEADROOM = 512;

	private final LlmProperties.Provider settings;
	private final JsonMapper json;

	public GroqProvider(LlmProperties props, JsonMapper json) {
		this.settings = props.groq();
		this.json = json;
	}

	@Override
	public String name() {
		return "groq";
	}

	@Override
	public boolean configured() {
		return settings.configured();
	}

	@Override
	public LlmProperties.Provider settings() {
		return settings;
	}

	ObjectNode body(LlmRequest r) {
		String effort = settings.thinkingLevel();
		boolean reasoning = effort != null && !effort.isBlank();
		ObjectNode body = json.createObjectNode().put("model", settings.model())
			.put("max_completion_tokens", r.maxTokens() + (reasoning ? REASONING_HEADROOM : 0))
			.put("temperature", r.temperature());
		if (reasoning) {
			body.put("reasoning_effort", effort.strip().toLowerCase(java.util.Locale.ROOT)).put("include_reasoning", false);
		}
		ArrayNode messages = body.putArray("messages");
		messages.addObject().put("role", "system").put("content", r.system());
		messages.addObject().put("role", "user").put("content", r.user());
		if (r.wantsTool()) {
			ArrayNode tools = body.putArray("tools");
			for (ToolSpec t : r.tools()) {
				tools.addObject().put("type", "function").putObject("function").put("name", t.name())
					.put("description", t.description()).set("parameters", t.parameters());
			}
			body.put("tool_choice", "required");
		}
		return body;
	}

	@Override
	public LlmResponse call(LlmRequest r, Duration timeout) throws Exception {
		String url = HttpLlm.trimSlash(settings.baseUrl()) + "/chat/completions";
		JsonNode res = HttpLlm.post(json, url, Map.of("Authorization", "Bearer " + settings.apiKey()), body(r),
				timeout);
		JsonNode message = res.path("choices").path(0).path("message");
		JsonNode call = message.path("tool_calls").path(0).path("function");
		if (call.isObject()) {
			JsonNode args = json.readTree(call.path("arguments").asString("{}"));
			return new LlmResponse(name(), null,
					new LlmResponse.ToolCall(call.path("name").asString(""), args.isObject() ? args : json.createObjectNode()));
		}
		String text = message.path("content").asString("").strip();
		if (r.wantsTool() || text.isEmpty()) {
			throw new LlmException("no usable output");
		}
		return new LlmResponse(name(), text, null);
	}

}
