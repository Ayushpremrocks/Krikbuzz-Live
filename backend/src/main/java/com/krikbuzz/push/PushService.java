package com.krikbuzz.push;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.krikbuzz.common.ApiException;
import com.krikbuzz.match.Ball;
import com.krikbuzz.match.MatchState;

import tools.jackson.databind.json.JsonMapper;

/**
 * Wicket alerts by Web Push. Only the simulator's lease holder bowls, so each wicket is sent
 * once. Best effort: sent after the ball is committed and published, off the bowling thread, with
 * bounded concurrency; a crash between commit and send loses that alert, never a ball.
 */
@Service
public class PushService {

	private static final Logger log = LoggerFactory.getLogger(PushService.class);
	private static final int MAX_IN_FLIGHT = 32;
	private static final Duration SEND_TIMEOUT = Duration.ofSeconds(5);

	private static final HttpClient CLIENT = HttpClient.newBuilder()
		.connectTimeout(Duration.ofSeconds(3))
		.followRedirects(HttpClient.Redirect.NEVER)
		.build();

	/** What a wicket alert says. Sent encrypted; the service worker shows it as is. */
	public record Alert(String title, String body, String tag, long seq) {
	}

	/** Counts from the last send, for tests and logs. */
	public record SendReport(int sent, int gone, int failed) {
	}

	private final PushProperties props;
	private final PushRepository repo;
	private final Vapid vapid;
	private final JsonMapper json;
	private final Clock clock;

	PushService(PushProperties props, PushRepository repo, Vapid vapid, JsonMapper json, Clock clock) {
		this.props = props;
		this.repo = repo;
		this.vapid = vapid;
		this.json = json;
		this.clock = clock;
	}

	public boolean enabled() {
		return props.enabled();
	}

	String publicKey() {
		return vapid.publicKey();
	}

	void subscribe(long userId, String endpoint, String p256dh, String auth) {
		URI uri = validEndpoint(endpoint);
		validKeys(p256dh, auth);
		repo.save(userId, uri.toString(), p256dh, auth, clock.instant(), props.maxPerUser());
	}

	boolean unsubscribe(long userId, String endpoint) {
		if (endpoint == null || endpoint.isBlank()) {
			throw ApiException.badRequest("endpoint: required");
		}
		return repo.delete(userId, endpoint);
	}

	boolean isSubscribed(long userId, String endpoint) {
		return endpoint != null && repo.exists(userId, endpoint);
	}

	/** https, a push service we know, no credentials or odd ports: we POST here on the user's behalf. */
	URI validEndpoint(String endpoint) {
		if (endpoint == null || endpoint.isBlank() || endpoint.length() > 1024) {
			throw ApiException.badRequest("endpoint: must be a push service URL of at most 1024 characters");
		}
		URI uri;
		try {
			uri = new URI(endpoint);
		}
		catch (Exception ex) {
			throw ApiException.badRequest("endpoint: not a valid URL");
		}
		String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
		boolean schemeOk = scheme.equals("https") || (props.allowHttp() && scheme.equals("http"));
		String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
		boolean hostOk = props.allowedHosts().stream()
			.map(h -> h.trim().toLowerCase(Locale.ROOT))
			.anyMatch(h -> h.startsWith(".") ? host.endsWith(h) && host.length() > h.length() : host.equals(h));
		boolean portOk = uri.getPort() == -1 || props.allowHttp();
		if (!schemeOk || !hostOk || !portOk || uri.getRawUserInfo() != null) {
			throw ApiException.badRequest("endpoint: not a recognised browser push service");
		}
		return uri;
	}

	private static void validKeys(String p256dh, String auth) {
		try {
			P256.publicKey(P256.b64(p256dh));
		}
		catch (RuntimeException ex) {
			throw ApiException.badRequest("keys.p256dh: must be a base64url P-256 public key");
		}
		byte[] secret;
		try {
			secret = P256.b64(auth);
		}
		catch (RuntimeException ex) {
			secret = new byte[0];
		}
		if (secret.length != 16) {
			throw ApiException.badRequest("keys.auth: must be a base64url 16-byte secret");
		}
	}

	/** Builds the alert now, on the bowling thread (the state moves on), then sends it off-thread. */
	public void onWicket(MatchState state, Ball ball) {
		if (!props.enabled() || !ball.isWicket()) {
			return;
		}
		Alert alert = alertFor(state, ball);
		Thread.ofVirtual().name("push-wicket-" + ball.seq()).start(() -> {
			try {
				SendReport r = send(alert);
				if (r.sent() + r.gone() + r.failed() > 0) {
					log.info("Wicket alert seq={} sent={} gone={} failed={}", ball.seq(), r.sent(), r.gone(), r.failed());
				}
			}
			catch (RuntimeException ex) {
				log.warn("Wicket alert seq={} failed: {}", ball.seq(), ex.toString());
			}
		});
	}

	static Alert alertFor(MatchState state, Ball ball) {
		MatchState.Innings inn = state.innings(ball.innings());
		MatchState.BatterLine out = inn.batters.get(ball.playerOut());
		String title = "WICKET! " + ball.playerOut()
				+ (out == null ? "" : " " + out.runs + " (" + out.balls + ")");
		String how = out == null || out.dismissal == null ? "" : out.dismissal + " · ";
		String body = how + inn.batting.name() + " " + inn.runs + "/" + inn.wickets + " (" + inn.overs() + " ov)";
		return new Alert(title, body, "wicket-" + ball.edition(), ball.seq());
	}

	/** Sends one alert to every subscription. Gone endpoints are deleted. */
	SendReport send(Alert alert) {
		byte[] payload = json.writeValueAsString(alert).getBytes(StandardCharsets.UTF_8);
		List<PushRepository.Subscription> subs = repo.all();
		Semaphore inFlight = new Semaphore(MAX_IN_FLIGHT);
		AtomicInteger sent = new AtomicInteger();
		AtomicInteger gone = new AtomicInteger();
		AtomicInteger failed = new AtomicInteger();
		try (var exec = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
			for (PushRepository.Subscription s : subs) {
				inFlight.acquireUninterruptibly();
				exec.submit(() -> {
					try {
						int status = sendOne(s, payload);
						if (status == 404 || status == 410) {
							repo.deleteGone(s.id());
							gone.incrementAndGet();
						}
						else if (status / 100 == 2) {
							sent.incrementAndGet();
						}
						else {
							failed.incrementAndGet();
						}
					}
					catch (Exception ex) {
						failed.incrementAndGet();
					}
					finally {
						inFlight.release();
					}
				});
			}
		}
		return new SendReport(sent.get(), gone.get(), failed.get());
	}

	private int sendOne(PushRepository.Subscription s, byte[] payload) throws Exception {
		URI uri = URI.create(s.endpoint());
		byte[] body = WebPushCrypto.encrypt(P256.b64(s.p256dh()), P256.b64(s.auth()), payload);
		HttpRequest req = HttpRequest.newBuilder(uri)
			.timeout(SEND_TIMEOUT)
			.header("Authorization", vapid.authorization(uri))
			.header("TTL", Long.toString(props.ttl().toSeconds()))
			.header("Urgency", "high")
			// A newer wicket replaces an undelivered older one on the push service.
			.header("Topic", "wicket")
			.header("Content-Encoding", "aes128gcm")
			.header("Content-Type", "application/octet-stream")
			.POST(HttpRequest.BodyPublishers.ofByteArray(body))
			.build();
		return CLIENT.sendAsync(req, HttpResponse.BodyHandlers.discarding())
			.get(SEND_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)
			.statusCode();
	}

}
