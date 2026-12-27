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
 * Google Gemini, REST {@code models/{model}:generateContent}. The key goes in the
 * {@code x-goog-api-key} header, never the URL, so it cannot end up in access logs.
 * With tools, {@code functionCallingConfig.mode = ANY} makes the model call one of them.
 */
@Component
@Order(1)
public class GeminiProvider implements LlmProvider {

	private final LlmProperties.Provider settings;
	private final JsonMapper json;

	public GeminiProvider(LlmProperties props, JsonMapper json) {
		this.settings = props.gemini();
		this.json = json;
	}

	@Override
	public String name() {
		return "gemini";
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
		ObjectNode body = json.createObjectNode();
		body.putObject("systemInstruction").putArray("parts").addObject().put("text", r.system());
		body.putArray("contents").addObject().put("role", "user").putArray("parts").addObject().put("text", r.user());
		ObjectNode gen = body.putObject("generationConfig").put("maxOutputTokens", r.maxTokens())
			.put("temperature", r.temperature());
		if (settings.thinkingLevel() != null && !settings.thinkingLevel().isBlank()) {
			gen.putObject("thinkingConfig").put("thinkingLevel", settings.thinkingLevel());
		}
		if (r.wantsTool()) {
			ArrayNode decls = body.putArray("tools").addObject().putArray("functionDeclarations");
			for (ToolSpec t : r.tools()) {
				decls.addObject().put("name", t.name()).put("description", t.description()).set("parameters",
						t.parameters());
			}
			body.putObject("toolConfig").putObject("functionCallingConfig").put("mode", "ANY");
		}
		return body;
	}

	@Override
	public LlmResponse call(LlmRequest r, Duration timeout) throws Exception {
		String url = HttpLlm.trimSlash(settings.baseUrl()) + "/models/" + settings.model() + ":generateContent";
		JsonNode res = HttpLlm.post(json, url, Map.of("x-goog-api-key", settings.apiKey()), body(r), timeout);
		JsonNode parts = res.path("candidates").path(0).path("content").path("parts");
		StringBuilder text = new StringBuilder();
		for (JsonNode part : parts) {
			if (part.path("thought").asBoolean(false)) {
				continue;
			}
			JsonNode call = part.path("functionCall");
			if (call.isObject()) {
				return new LlmResponse(name(), null, new LlmResponse.ToolCall(call.path("name").asString(""),
						call.path("args").isObject() ? call.path("args") : json.createObjectNode()));
			}
			text.append(part.path("text").asString(""));
		}
		if (r.wantsTool() || text.isEmpty()) {
			throw new LlmException("no usable output (finishReason "
					+ res.path("candidates").path(0).path("finishReason").asString("none") + ")");
		}
		return new LlmResponse(name(), text.toString().strip(), null);
	}

}
