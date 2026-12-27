package com.krikbuzz.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Gemini and Groq request and response formats, against a local stub server. */
class ProviderWireTest {

	static final JsonMapper JSON = JsonMapper.builder().build();

	HttpServer server;
	final AtomicReference<HttpExchange> lastExchange = new AtomicReference<>();
	final AtomicReference<String> lastBody = new AtomicReference<>();
	volatile int status = 200;
	volatile String reply = "{}";
	volatile long delayMs;

	@BeforeEach
	void start() throws IOException {
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/", ex -> {
			lastExchange.set(ex);
			lastBody.set(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
			try {
				Thread.sleep(delayMs);
			}
			catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
			byte[] out = reply.getBytes(StandardCharsets.UTF_8);
			ex.sendResponseHeaders(status, out.length);
			try (OutputStream os = ex.getResponseBody()) {
				os.write(out);
			}
		});
		server.start();
	}

	@AfterEach
	void stop() {
		server.stop(0);
	}

	String base() {
		return "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
	}

	LlmProperties props(String thinking) {
		return props(thinking, "");
	}

	LlmProperties props(String thinking, String groqEffort) {
		return new LlmProperties(new LlmProperties.Provider("gem-key", "gemini-test", base(), 10, 100, thinking),
				new LlmProperties.Provider("groq-key", "groq-test", base(), 10, 100, groqEffort), 0.4, 3,
				Duration.ofSeconds(30), "highlights", Duration.ofSeconds(2), Duration.ofSeconds(3));
	}

	static ToolSpec tool() {
		return new ToolSpec("score", "The score", JSON.readTree("{\"type\":\"object\",\"properties\":{}}"));
	}

	static LlmRequest text() {
		return new LlmRequest(LlmRequest.Purpose.COMMENTARY, "be brief", "{\"runs\":4}", null, 60, 0.9,
				Duration.ofSeconds(2));
	}

	static LlmRequest withTool() {
		return new LlmRequest(LlmRequest.Purpose.ASK, "route", "<question>score?</question>", List.of(tool()), 200, 0,
				Duration.ofSeconds(2));
	}

	@Test
	void geminiSendsTheKeyInAHeaderAndTheDocumentedBody() throws Exception {
		reply = """
				{"candidates":[{"content":{"parts":[{"text":"thinking...","thought":true},{"text":"Four! Lovely shot."}]}}]}""";
		LlmResponse res = new GeminiProvider(props("MINIMAL"), JSON).call(text(), Duration.ofSeconds(2));

		assertThat(res.text()).isEqualTo("Four! Lovely shot.");
		HttpExchange ex = lastExchange.get();
		assertThat(ex.getRequestURI().getPath()).isEqualTo("/v1/models/gemini-test:generateContent");
		assertThat(ex.getRequestURI().getQuery()).as("key never in the URL").isNull();
		assertThat(ex.getRequestHeaders().getFirst("x-goog-api-key")).isEqualTo("gem-key");
		JsonNode body = JSON.readTree(lastBody.get());
		assertThat(body.at("/systemInstruction/parts/0/text").asString()).isEqualTo("be brief");
		assertThat(body.at("/contents/0/role").asString()).isEqualTo("user");
		assertThat(body.at("/contents/0/parts/0/text").asString()).isEqualTo("{\"runs\":4}");
		assertThat(body.at("/generationConfig/maxOutputTokens").asInt()).isEqualTo(60);
		assertThat(body.at("/generationConfig/thinkingConfig/thinkingLevel").asString()).isEqualTo("MINIMAL");
		assertThat(body.has("tools")).isFalse();
	}

	@Test
	void geminiOmitsThinkingConfigWhenBlankAndForcesAToolCallWithModeAny() throws Exception {
		reply = """
				{"candidates":[{"content":{"parts":[{"functionCall":{"name":"batter_figures","args":{"player":"Kale"}}}]}}]}""";
		LlmResponse res = new GeminiProvider(props(""), JSON).call(withTool(), Duration.ofSeconds(2));

		assertThat(res.toolCall().name()).isEqualTo("batter_figures");
		assertThat(res.toolCall().args().path("player").asString()).isEqualTo("Kale");
		JsonNode body = JSON.readTree(lastBody.get());
		assertThat(body.at("/generationConfig").has("thinkingConfig")).isFalse();
		assertThat(body.at("/tools/0/functionDeclarations/0/name").asString()).isEqualTo("score");
		assertThat(body.at("/toolConfig/functionCallingConfig/mode").asString()).isEqualTo("ANY");
	}

	@Test
	void geminiTextWhenAToolWasRequiredIsAFailure() {
		reply = """
				{"candidates":[{"content":{"parts":[{"text":"The score is 200/1"}]}}]}""";
		assertThatThrownBy(() -> new GeminiProvider(props(""), JSON).call(withTool(), Duration.ofSeconds(2)))
			.isInstanceOf(LlmException.class);
	}

	@Test
	void groqUsesBearerAuthAndRequiredToolChoiceAndParsesStringArguments() throws Exception {
		reply = """
				{"choices":[{"message":{"role":"assistant","tool_calls":[{"id":"c1","type":"function",
				"function":{"name":"over_summary","arguments":"{\\"over\\": 5}"}}]}}]}""";
		LlmResponse res = new GroqProvider(props(""), JSON).call(withTool(), Duration.ofSeconds(2));

		assertThat(res.toolCall().name()).isEqualTo("over_summary");
		assertThat(res.toolCall().args().path("over").asInt()).isEqualTo(5);
		assertThat(lastExchange.get().getRequestURI().getPath()).isEqualTo("/v1/chat/completions");
		assertThat(lastExchange.get().getRequestHeaders().getFirst("Authorization")).isEqualTo("Bearer groq-key");
		JsonNode body = JSON.readTree(lastBody.get());
		assertThat(body.path("model").asString()).isEqualTo("groq-test");
		assertThat(body.path("tool_choice").asString()).isEqualTo("required");
		assertThat(body.at("/tools/0/type").asString()).isEqualTo("function");
		assertThat(body.at("/tools/0/function/name").asString()).isEqualTo("score");
		assertThat(body.at("/messages/0/role").asString()).isEqualTo("system");
		assertThat(body.at("/messages/1/content").asString()).isEqualTo("<question>score?</question>");
	}

	@Test
	void groqReasoningModelsGetLowEffortHiddenReasoningAndHeadroomForIt() throws Exception {
		reply = "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"Four!\"}}]}";
		new GroqProvider(props("", "LOW"), JSON).call(text(), Duration.ofSeconds(2));

		JsonNode body = JSON.readTree(lastBody.get());
		assertThat(body.path("reasoning_effort").asString()).isEqualTo("low");
		assertThat(body.path("include_reasoning").asBoolean(true)).isFalse();
		// The caller's 60-token answer budget survives reasoning (which counts toward the limit).
		assertThat(body.path("max_completion_tokens").asInt()).isEqualTo(60 + GroqProvider.REASONING_HEADROOM);
	}

	@Test
	void groqWithoutAReasoningEffortSendsNoReasoningFields() throws Exception {
		reply = "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"Four!\"}}]}";
		new GroqProvider(props(""), JSON).call(text(), Duration.ofSeconds(2));

		JsonNode body = JSON.readTree(lastBody.get());
		assertThat(body.has("reasoning_effort")).isFalse();
		assertThat(body.has("include_reasoning")).isFalse();
		assertThat(body.path("max_completion_tokens").asInt()).isEqualTo(60);
	}

	@Test
	void groqPlainTextReply() throws Exception {
		reply = """
				{"choices":[{"message":{"role":"assistant","content":" OK "}}]}""";
		assertThat(new GroqProvider(props(""), JSON).call(text(), Duration.ofSeconds(2)).text()).isEqualTo("OK");
		assertThat(JSON.readTree(lastBody.get()).has("tools")).isFalse();
	}

	@Test
	void anHttpErrorBecomesAnLlmExceptionWithItsStatus() {
		status = 429;
		reply = "{\"error\":{\"message\":\"quota\"}}";
		assertThatThrownBy(() -> new GroqProvider(props(""), JSON).call(text(), Duration.ofSeconds(2)))
			.isInstanceOfSatisfying(LlmException.class, e -> assertThat(e.status()).isEqualTo(429));
	}

	@Test
	void aSlowProviderTimesOutWithinItsBudget() {
		delayMs = 1_500;
		reply = "{\"choices\":[{\"message\":{\"content\":\"late\"}}]}";
		long start = System.nanoTime();
		assertThatThrownBy(() -> new GroqProvider(props(""), JSON).call(text(), Duration.ofMillis(300)))
			.isInstanceOf(Exception.class);
		assertThat((System.nanoTime() - start) / 1_000_000).isLessThan(1_200);
	}

}
