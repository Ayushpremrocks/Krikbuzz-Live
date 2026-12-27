package com.krikbuzz.support;

import java.util.ArrayList;
import java.util.List;

import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

import com.krikbuzz.KrikbuzzApplication;
import com.krikbuzz.TestcontainersConfiguration;

/**
 * Real application instances in one JVM sharing one PostgreSQL and one Redis, exactly like
 * app1 and app2 behind Caddy. Each instance has its own port, instance id, hub and simulator,
 * so cross-instance fan-out, replay and lease failover can be tested end to end.
 */
public final class AppCluster implements AutoCloseable {

	/** Fast settings so tests see many balls and quick takeovers. Gaps scale with these. */
	public static final long BALL_INTERVAL_MS = 150;
	public static final long LEASE_TTL_MS = 600;
	public static final long LEASE_RETRY_MS = 75;

	public record Instance(String id, ConfigurableApplicationContext context, int port) {

		public String http(String path) {
			return "http://localhost:" + port + path;
		}

		public String ws(String query) {
			return "ws://localhost:" + port + "/ws" + query;
		}

		public <T> T bean(Class<T> type) {
			return context.getBean(type);
		}
	}

	private final PostgreSQLContainer postgres = new PostgreSQLContainer(
			DockerImageName.parse(TestcontainersConfiguration.POSTGRES_IMAGE));
	private final GenericContainer<?> redis = new GenericContainer<>(
			DockerImageName.parse(TestcontainersConfiguration.REDIS_IMAGE)).withExposedPorts(6379);
	private final List<Instance> instances = new ArrayList<>();

	public AppCluster() {
		postgres.start();
		redis.start();
	}

	/** Starts an instance; instances start one at a time so Flyway migrates once. */
	public Instance start(String instanceId, boolean simulator) {
		ConfigurableApplicationContext ctx = new SpringApplicationBuilder(KrikbuzzApplication.class).run(
				"--server.port=0",
				"--spring.datasource.url=" + postgres.getJdbcUrl(),
				"--spring.datasource.username=" + postgres.getUsername(),
				"--spring.datasource.password=" + postgres.getPassword(),
				"--spring.data.redis.host=" + redis.getHost(),
				"--spring.data.redis.port=" + redis.getMappedPort(6379),
				"--krikbuzz.instance-id=" + instanceId,
				"--krikbuzz.sim.enabled=" + simulator,
				"--krikbuzz.sim.ball-interval=" + BALL_INTERVAL_MS + "ms",
				"--krikbuzz.sim.lease-ttl=" + LEASE_TTL_MS + "ms",
				"--krikbuzz.sim.lease-renew=150ms",
				"--krikbuzz.sim.lease-retry=" + LEASE_RETRY_MS + "ms",
				"--krikbuzz.sim.seed=42");
		int port = Integer.parseInt(ctx.getEnvironment().getProperty("local.server.port"));
		Instance instance = new Instance(instanceId, ctx, port);
		instances.add(instance);
		return instance;
	}

	public void stop(Instance instance) {
		instance.context().close();
		instances.remove(instance);
	}

	@Override
	public void close() {
		new ArrayList<>(instances).forEach(this::stop);
		redis.stop();
		postgres.stop();
	}

}
