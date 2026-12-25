package com.krikbuzz.common;

import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Contract endpoint: {@code GET /api/health -> {"status":"ok"}}.
 *
 * <p>This is a liveness answer: the process is up and serving HTTP. Caddy uses it to pick
 * healthy upstreams. Deeper readiness (database, Redis) is at /actuator/health/readiness,
 * which Docker's healthcheck uses and which is not exposed publicly.
 */
@RestController
public class HealthController {

	private static final Map<String, String> OK = Map.of("status", "ok");

	@GetMapping("/api/health")
	public Map<String, String> health() {
		return OK;
	}

}
