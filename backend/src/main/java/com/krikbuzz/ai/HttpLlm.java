package com.krikbuzz.ai;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Shared HTTP plumbing for the providers: one JSON POST with a hard timeout. */
final class HttpLlm {

	private static final HttpClient CLIENT = HttpClient.newBuilder()
		.connectTimeout(Duration.ofSeconds(2))
		.followRedirects(HttpClient.Redirect.NEVER)
		.build();

	private HttpLlm() {
	}

	static JsonNode post(JsonMapper json, String url, Map<String, String> headers, JsonNode body, Duration timeout)
			throws Exception {
		HttpRequest.Builder req = HttpRequest.newBuilder(URI.create(url))
			.timeout(timeout)
			.header("Content-Type", "application/json")
			.POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
		headers.forEach(req::header);
		// sendAsync + get(timeout) also bounds the body read, not only the wait for headers.
		HttpResponse<String> res = CLIENT.sendAsync(req.build(), HttpResponse.BodyHandlers.ofString())
			.get(timeout.toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS);
		if (res.statusCode() / 100 != 2) {
			// Never echo the body: it can quote the request. The status says enough.
			throw new LlmException("HTTP " + res.statusCode(), res.statusCode());
		}
		return json.readTree(res.body());
	}

	static String trimSlash(String url) {
		return url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
	}

}
