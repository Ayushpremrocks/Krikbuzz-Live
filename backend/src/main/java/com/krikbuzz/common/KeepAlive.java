package com.krikbuzz.common;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * Free hosting tiers (Render) stop a service after 15 minutes without inbound traffic, which
 * would pause the match. When {@code krikbuzz.keepalive-url} is set (on Render it defaults to
 * the service's public URL), this requests {@code <url>/api/health} on a fixed interval through
 * the public edge so the service stays up. Blank URL: does nothing.
 */
@Component
public class KeepAlive implements SmartLifecycle {

	private static final Logger log = LoggerFactory.getLogger(KeepAlive.class);

	private final URI target;
	private final Duration interval;
	private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
	private ScheduledExecutorService scheduler;

	public KeepAlive(@Value("${krikbuzz.keepalive-url:}") String baseUrl,
			@Value("${krikbuzz.keepalive-interval:5m}") Duration interval) {
		this.target = StringUtils.hasText(baseUrl)
				? URI.create(baseUrl.replaceAll("/+$", "") + "/api/health") : null;
		this.interval = interval;
	}

	/** Sends one request and reports the status code, or -1 if it failed. */
	int ping() {
		try {
			HttpRequest req = HttpRequest.newBuilder(target).timeout(Duration.ofSeconds(20)).GET().build();
			int status = http.send(req, HttpResponse.BodyHandlers.discarding()).statusCode();
			if (status != 200) {
				log.warn("Keep-alive {} returned {}", target, status);
			}
			return status;
		}
		catch (Exception e) {
			if (e instanceof InterruptedException) {
				Thread.currentThread().interrupt();
			}
			log.warn("Keep-alive {} failed: {}", target, e.toString());
			return -1;
		}
	}

	boolean enabled() {
		return target != null;
	}

	@Override
	public void start() {
		if (!enabled()) {
			return;
		}
		scheduler = Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().name("keepalive").factory());
		long periodMs = interval.toMillis();
		scheduler.scheduleAtFixedRate(this::ping, periodMs, periodMs, TimeUnit.MILLISECONDS);
		log.info("Keep-alive pinging {} every {}", target, interval);
	}

	@Override
	public void stop() {
		if (scheduler != null) {
			scheduler.shutdownNow();
			scheduler = null;
		}
	}

	@Override
	public boolean isRunning() {
		return scheduler != null;
	}

}
