package com.krikbuzz.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.sun.net.httpserver.HttpServer;

class KeepAliveTest {

	private HttpServer server;
	private final List<String> paths = new CopyOnWriteArrayList<>();
	private final CountDownLatch threePings = new CountDownLatch(3);

	@BeforeEach
	void startServer() throws Exception {
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/", exchange -> {
			paths.add(exchange.getRequestURI().getPath());
			exchange.sendResponseHeaders(200, -1);
			exchange.close();
			threePings.countDown();
		});
		server.start();
	}

	@AfterEach
	void stopServer() {
		server.stop(0);
	}

	private String base() {
		return "http://127.0.0.1:" + server.getAddress().getPort();
	}

	@Test
	void pingRequestsTheHealthEndpointOfTheConfiguredUrl() {
		KeepAlive keepAlive = new KeepAlive(base() + "/", Duration.ofMinutes(5));

		assertThat(keepAlive.ping()).isEqualTo(200);
		assertThat(paths).containsExactly("/api/health");
	}

	@Test
	void startedKeepAlivePingsRepeatedlyUntilStopped() throws Exception {
		KeepAlive keepAlive = new KeepAlive(base(), Duration.ofMillis(50));

		keepAlive.start();
		try {
			assertThat(threePings.await(5, TimeUnit.SECONDS)).isTrue();
			assertThat(keepAlive.isRunning()).isTrue();
		}
		finally {
			keepAlive.stop();
		}
		assertThat(keepAlive.isRunning()).isFalse();
	}

	@Test
	void blankUrlDisablesKeepAliveEntirely() {
		KeepAlive keepAlive = new KeepAlive("", Duration.ofMillis(50));

		keepAlive.start();

		assertThat(keepAlive.enabled()).isFalse();
		assertThat(keepAlive.isRunning()).isFalse();
	}

	@Test
	void unreachableTargetIsReportedNotThrown() {
		server.stop(0);
		KeepAlive keepAlive = new KeepAlive(base(), Duration.ofMinutes(5));

		assertThat(keepAlive.ping()).isEqualTo(-1);
	}

}
