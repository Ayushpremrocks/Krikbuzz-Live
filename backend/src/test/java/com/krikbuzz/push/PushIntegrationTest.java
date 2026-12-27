package com.krikbuzz.push;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.Signature;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.krikbuzz.TestcontainersConfiguration;
import com.krikbuzz.match.Ball;
import com.krikbuzz.match.MatchEngine;
import com.krikbuzz.match.MatchState;
import com.sun.net.httpserver.HttpServer;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Wicket alerts end to end: subscribe over the API, then a local stub plays the push service.
 * It checks VAPID and decrypts each message as a browser would. The simulator bowls fast here,
 * so a real wicket from the engine must reach the stub too.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestcontainersConfiguration.class)
class PushIntegrationTest {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	/** A push-service request as the stub saw it. */
	record Received(String path, Map<String, String> headers, byte[] body) {
	}

	static final HttpServer STUB;
	static final List<Received> RECEIVED = new CopyOnWriteArrayList<>();
	/** Status the stub answers per path; 201 by default. */
	static final Map<String, Integer> STATUS = new ConcurrentHashMap<>();

	static {
		try {
			STUB = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		}
		catch (IOException ex) {
			throw new IllegalStateException(ex);
		}
		STUB.createContext("/push/", ex -> {
			Map<String, String> headers = new ConcurrentHashMap<>();
			ex.getRequestHeaders().forEach((k, v) -> headers.put(k.toLowerCase(), v.getFirst()));
			RECEIVED.add(new Received(ex.getRequestURI().getPath(), headers, ex.getRequestBody().readAllBytes()));
			ex.sendResponseHeaders(STATUS.getOrDefault(ex.getRequestURI().getPath(), 201), -1);
			ex.close();
		});
		STUB.start();
	}

	@AfterAll
	static void stop() {
		STUB.stop(0);
	}

	@DynamicPropertySource
	static void props(DynamicPropertyRegistry r) {
		r.add("krikbuzz.instance-id", () -> "push-test");
		r.add("krikbuzz.push.allowed-hosts", () -> "127.0.0.1,fcm.googleapis.com,.push.services.mozilla.com");
		r.add("krikbuzz.push.allow-http", () -> "true");
		r.add("krikbuzz.push.subject", () -> "mailto:ops@example.com");
		// This context owns its containers, so it may bowl fast.
		r.add("krikbuzz.sim.enabled", () -> "true");
		r.add("krikbuzz.sim.ball-interval", () -> "300ms");
	}

	@LocalServerPort
	int port;

	@Autowired
	PushService push;

	@Autowired
	Vapid vapid;

	@Autowired
	JdbcClient jdbc;

	private final HttpClient http = HttpClient.newHttpClient();

	/** A browser's side of a subscription: its key pair and auth secret. */
	record Browser(String endpoint, KeyPair keys, byte[] auth) {

		static Browser create() {
			byte[] auth = new byte[16];
			new Random().nextBytes(auth);
			return new Browser("http://127.0.0.1:" + STUB.getAddress().getPort() + "/push/" + UUID.randomUUID(),
					P256.generate(), auth);
		}

		String json() {
			return JSON.createObjectNode().put("endpoint", endpoint)
				.set("keys", JSON.createObjectNode().put("p256dh", P256.b64(P256.raw((ECPublicKey) keys.getPublic())))
					.put("auth", P256.b64(auth)))
				.toString();
		}

		String path() {
			return URI.create(endpoint).getPath();
		}

		/** RFC 8291 decryption, as the browser does it. */
		JsonNode decrypt(byte[] message) throws Exception {
			ByteBuffer buf = ByteBuffer.wrap(message);
			byte[] salt = new byte[16];
			buf.get(salt);
			int rs = buf.getInt();
			byte[] asPublic = new byte[buf.get()];
			buf.get(asPublic);
			byte[] ciphertext = new byte[buf.remaining()];
			buf.get(ciphertext);
			assertThat(rs).isEqualTo(4096);

			byte[] uaPublic = P256.raw((ECPublicKey) keys.getPublic());
			byte[] ecdh = P256.ecdh((ECPrivateKey) keys.getPrivate(), P256.publicKey(asPublic));
			byte[] ikm = WebPushCrypto.hmac(WebPushCrypto.hmac(auth, ecdh), WebPushCrypto
				.concat("WebPush: info\0".getBytes(StandardCharsets.US_ASCII), uaPublic, asPublic, new byte[] { 1 }));
			byte[] prk = WebPushCrypto.hmac(salt, ikm);
			byte[] cek = Arrays.copyOf(WebPushCrypto.hmac(prk, "Content-Encoding: aes128gcm\0\1".getBytes(StandardCharsets.US_ASCII)), 16);
			byte[] nonce = Arrays.copyOf(WebPushCrypto.hmac(prk, "Content-Encoding: nonce\0\1".getBytes(StandardCharsets.US_ASCII)), 12);
			Cipher gcm = Cipher.getInstance("AES/GCM/NoPadding");
			gcm.init(Cipher.DECRYPT_MODE, new SecretKeySpec(cek, "AES"), new GCMParameterSpec(128, nonce));
			byte[] padded = gcm.doFinal(ciphertext);
			int end = padded.length - 1;
			while (padded[end] == 0) {
				end--;
			}
			assertThat(padded[end]).as("last-record delimiter").isEqualTo((byte) 2);
			return JSON.readTree(new String(padded, 0, end, StandardCharsets.UTF_8));
		}
	}

	record Res(int status, JsonNode body) {
	}

	private Res call(String method, String path, String body, String token) throws Exception {
		HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
			.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
		if (body != null) {
			b.header("Content-Type", "application/json");
		}
		if (token != null) {
			b.header("Authorization", "Bearer " + token);
		}
		HttpResponse<String> res = http.send(b.build(), HttpResponse.BodyHandlers.ofString());
		return new Res(res.statusCode(), res.body().isBlank() ? JSON.nullNode() : JSON.readTree(res.body()));
	}

	private String fanToken() throws Exception {
		String body = JSON.createObjectNode().put("email", "p-" + UUID.randomUUID() + "@example.com")
			.put("password", "password123").put("name", "Push Fan").toString();
		return call("POST", "/api/auth/signup", body, null).body().path("token").asString();
	}

	private static void until(Duration max, java.util.function.BooleanSupplier ok) throws InterruptedException {
		long deadline = System.nanoTime() + max.toNanos();
		while (!ok.getAsBoolean()) {
			if (System.nanoTime() > deadline) {
				throw new AssertionError("condition not met within " + max);
			}
			Thread.sleep(50);
		}
	}

	private List<Received> to(Browser b) {
		return RECEIVED.stream().filter(r -> r.path().equals(b.path())).toList();
	}

	private long rows(Browser b) {
		return jdbc.sql("SELECT count(*) FROM push_subscriptions WHERE endpoint = :e").param("e", b.endpoint())
			.query(Long.class).single();
	}

	@Test
	void theVapidKeyIsPublic() throws Exception {
		Res res = call("GET", "/api/push/key", null, null);

		assertThat(res.status()).isEqualTo(200);
		assertThat(res.body().path("enabled").asBoolean()).isTrue();
		assertThat(P256.b64(res.body().path("publicKey").asString())).hasSize(65);
	}

	@Test
	void subscribingNeedsAToken() throws Exception {
		Res res = call("POST", "/api/push/subscriptions", Browser.create().json(), null);

		assertThat(res.status()).isEqualTo(401);
	}

	@Test
	void onlyKnownPushServicesAndValidKeysAreAccepted() throws Exception {
		String token = fanToken();
		Browser b = Browser.create();
		String keys = JSON.readTree(b.json()).path("keys").toString();

		for (String endpoint : List.of("https://evil.example.com/push/1", "https://fcm.googleapis.com.evil.com/x",
				"file:///etc/passwd", "https://user@fcm.googleapis.com/x", "")) {
			Res res = call("POST", "/api/push/subscriptions", "{\"endpoint\":" + JSON.writeValueAsString(endpoint)
					+ ",\"keys\":" + keys + "}", token);
			assertThat(res.status()).as(endpoint).isEqualTo(400);
			assertThat(res.body().path("error").asString()).isEqualTo("validation_failed");
		}
		Res badKey = call("POST", "/api/push/subscriptions",
				"{\"endpoint\":\"" + b.endpoint() + "\",\"keys\":{\"p256dh\":\"AAAA\",\"auth\":\"" + P256.b64(b.auth()) + "\"}}", token);
		assertThat(badKey.status()).isEqualTo(400);
		Res badAuth = call("POST", "/api/push/subscriptions", "{\"endpoint\":\"" + b.endpoint()
				+ "\",\"keys\":{\"p256dh\":" + JSON.writeValueAsString(JSON.readTree(keys).path("p256dh").asString())
				+ ",\"auth\":\"AAAA\"}}", token);
		assertThat(badAuth.status()).isEqualTo(400);
		Res noKeys = call("POST", "/api/push/subscriptions", "{\"endpoint\":\"" + b.endpoint() + "\"}", token);
		assertThat(noKeys.status()).isEqualTo(400);
		assertThat(rows(b)).isZero();
	}

	@Test
	void anAlertIsSignedWithVapidAndOnlyTheBrowserCanReadIt() throws Exception {
		String token = fanToken();
		Browser b = Browser.create();
		assertThat(call("POST", "/api/push/subscriptions", b.json(), token).status()).isEqualTo(201);
		assertThat(call("GET", "/api/push/subscriptions?endpoint=" + b.endpoint(), null, token).body()
			.path("subscribed").asBoolean()).isTrue();

		push.send(new PushService.Alert("WICKET! A. Test 12 (9)", "b Bowler · Team 40/2 (5.1 ov)", "wicket-1", 42));

		until(Duration.ofSeconds(5), () -> !to(b).isEmpty());
		Received r = to(b).getLast();
		assertThat(r.headers()).containsEntry("content-encoding", "aes128gcm")
			.containsEntry("ttl", "120")
			.containsEntry("urgency", "high")
			.containsEntry("topic", "wicket");
		JsonNode alert = b.decrypt(r.body());
		assertThat(alert.path("title").asString()).isEqualTo("WICKET! A. Test 12 (9)");
		assertThat(alert.path("seq").asLong()).isEqualTo(42);

		// Authorization: vapid t=<ES256 JWT>, k=<our public key>
		String auth = r.headers().get("authorization");
		assertThat(auth).startsWith("vapid t=").contains(", k=" + vapid.publicKey());
		String jwt = auth.substring("vapid t=".length(), auth.indexOf(','));
		String[] parts = jwt.split("\\.");
		Signature es256 = Signature.getInstance("SHA256withECDSAinP1363Format");
		es256.initVerify(vapid.jcaPublicKey());
		es256.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
		assertThat(es256.verify(P256.b64(parts[2]))).isTrue();
		JsonNode claims = JSON.readTree(P256.b64(parts[1]));
		assertThat(claims.path("aud").asString()).isEqualTo("http://127.0.0.1:" + STUB.getAddress().getPort());
		assertThat(claims.path("sub").asString()).isEqualTo("mailto:ops@example.com");
		assertThat(claims.path("exp").asLong()).isBetween(Instant.now().getEpochSecond(),
				Instant.now().plus(Duration.ofHours(24)).getEpochSecond());
	}

	@Test
	void anEndpointThePushServiceSaysIsGoneIsDeleted() throws Exception {
		String token = fanToken();
		Browser b = Browser.create();
		STATUS.put(b.path(), 410);
		call("POST", "/api/push/subscriptions", b.json(), token);
		assertThat(rows(b)).isOne();

		push.send(new PushService.Alert("t", "b", "wicket-1", 1));

		until(Duration.ofSeconds(5), () -> rows(b) == 0);
	}

	@Test
	void unsubscribingRemovesOnlyYourOwnEndpoint() throws Exception {
		String mine = fanToken();
		String other = fanToken();
		Browser b = Browser.create();
		call("POST", "/api/push/subscriptions", b.json(), mine);
		String body = "{\"endpoint\":\"" + b.endpoint() + "\"}";

		assertThat(call("DELETE", "/api/push/subscriptions", body, other).status()).isEqualTo(204);
		assertThat(rows(b)).isOne();
		assertThat(call("DELETE", "/api/push/subscriptions", body, mine).status()).isEqualTo(204);
		assertThat(rows(b)).isZero();
	}

	@Test
	void aFanKeepsAtMostFiveBrowsersAndResubscribingIsIdempotent() throws Exception {
		String token = fanToken();
		Browser first = Browser.create();
		call("POST", "/api/push/subscriptions", first.json(), token);
		call("POST", "/api/push/subscriptions", first.json(), token);
		assertThat(rows(first)).isOne();
		for (int i = 0; i < 5; i++) {
			assertThat(call("POST", "/api/push/subscriptions", Browser.create().json(), token).status()).isEqualTo(201);
		}

		assertThat(rows(first)).as("oldest dropped").isZero();
	}

	@Test
	void aRealWicketFromTheSimulatorReachesASubscribedBrowser() throws Exception {
		String token = fanToken();
		Browser b = Browser.create();
		call("POST", "/api/push/subscriptions", b.json(), token);

		until(Duration.ofSeconds(60), () -> !to(b).isEmpty());
		JsonNode alert = b.decrypt(to(b).getFirst().body());
		long seq = alert.path("seq").asLong();
		String playerOut = jdbc.sql("SELECT player_out FROM balls WHERE match_id = 'demo' AND seq = :s")
			.param("s", seq).query(String.class).single();
		assertThat(playerOut).as("the alert's ball is a stored wicket").isNotNull();
		assertThat(alert.path("title").asString()).startsWith("WICKET! " + playerOut);
		assertThat(alert.path("body").asString()).matches(".* \\d+/\\d+ \\(\\d+\\.\\d ov\\)");
	}

	@Test
	void theAlertNamesTheBatterTheirScoreAndTheTeamTotal() {
		Random rng = new Random(7);
		MatchState state = new MatchState(MatchEngine.newEdition(1, rng));
		Ball wicket = null;
		for (int i = 0; i < 300 && wicket == null; i++) {
			Ball b = MatchEngine.next(state, rng).withSeq(i + 1, i);
			state.apply(b);
			if (b.isWicket()) {
				wicket = b;
			}
		}
		assertThat(wicket).isNotNull();
		MatchState.Innings inn = state.innings(wicket.innings());
		MatchState.BatterLine out = inn.batters.get(wicket.playerOut());

		PushService.Alert alert = PushService.alertFor(state, wicket);

		assertThat(alert.title()).isEqualTo("WICKET! " + wicket.playerOut() + " " + out.runs + " (" + out.balls + ")");
		assertThat(alert.body()).isEqualTo(out.dismissal + " · " + inn.batting.name() + " " + inn.runs + "/"
				+ inn.wickets + " (" + inn.overs() + " ov)");
		assertThat(alert.seq()).isEqualTo(wicket.seq());
	}

	@Test
	void derivedVapidKeysAreStableForOneSecretAndDifferAcrossSecrets() {
		BigInteger a = Vapid.derive("a".repeat(40));

		assertThat(Vapid.derive("a".repeat(40))).isEqualTo(a);
		assertThat(Vapid.derive("b".repeat(40))).isNotEqualTo(a);
		assertThat(a.signum()).isPositive();
		assertThat(a).isLessThan(P256.PARAMS.getOrder());
	}

}
