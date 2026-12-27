package com.krikbuzz;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;

/**
 * Single-service hosting: the React build is packaged under {@code static/} (a stand-in build
 * lives in src/test/resources/static). Client routes must get index.html, hashed assets must be
 * cached forever, and API paths must keep their JSON 404 instead of falling back to the page.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
@TestPropertySource(properties = "krikbuzz.instance-id=test-instance")
class SpaServingIntegrationTest {

	@LocalServerPort
	int port;

	private final HttpClient http = HttpClient.newHttpClient();

	private HttpResponse<String> get(String path) throws Exception {
		return http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).build(),
				HttpResponse.BodyHandlers.ofString());
	}

	@Test
	void rootServesIndexHtmlThatAlwaysRevalidates() throws Exception {
		HttpResponse<String> res = get("/");

		assertThat(res.statusCode()).isEqualTo(200);
		assertThat(res.body()).contains("krikbuzz-test-index");
		assertThat(res.headers().firstValue("Cache-Control")).hasValue("no-cache");
	}

	@Test
	void clientSideRouteFallsBackToIndexHtml() throws Exception {
		HttpResponse<String> res = get("/match/demo/live");

		assertThat(res.statusCode()).isEqualTo(200);
		assertThat(res.body()).contains("krikbuzz-test-index");
	}

	@Test
	void hashedAssetIsServedWithImmutableLongCache() throws Exception {
		HttpResponse<String> res = get("/assets/app-abc123.js");

		assertThat(res.statusCode()).isEqualTo(200);
		assertThat(res.body()).contains("krikbuzz-test-asset");
		assertThat(res.headers().firstValue("Cache-Control"))
			.hasValueSatisfying(cc -> assertThat(cc).contains("max-age=31536000").contains("immutable"));
	}

	@Test
	void missingAssetIsA404NotTheIndexPage() throws Exception {
		HttpResponse<String> res = get("/assets/missing-999.js");

		assertThat(res.statusCode()).isEqualTo(404);
		assertThat(res.body()).doesNotContain("krikbuzz-test-index");
	}

	@Test
	void unknownApiPathKeepsTheJsonErrorInsteadOfTheIndexPage() throws Exception {
		HttpResponse<String> res = get("/api/nope/deeper");

		assertThat(res.statusCode()).isEqualTo(404);
		assertThat(res.body()).contains("\"error\":\"not_found\"").doesNotContain("krikbuzz-test-index");
	}

	@Test
	void healthStillReturnsJson() throws Exception {
		HttpResponse<String> res = get("/api/health");

		assertThat(res.statusCode()).isEqualTo(200);
		assertThat(res.body()).isEqualTo("{\"status\":\"ok\"}");
	}

}
