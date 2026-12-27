package com.krikbuzz.match;

import java.util.Set;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.krikbuzz.common.ApiException;

/**
 * Admin-only simulator control (SecurityConfig enforces 401/403 before this runs).
 * Phase 2 returns the idle state; Phase 3 wires it to the simulator lease and editions.
 */
@RestController
public class SimulateController {

	static final Set<String> ACTIONS = Set.of("status", "restart");

	public record SimulateRequest(String action) {
	}

	public record SimulateResponse(String status, int edition, long lastSeq, String leaseHolder) {
	}

	@PostMapping("/api/matches/{id}/simulate")
	SimulateResponse simulate(@PathVariable String id, @RequestBody(required = false) SimulateRequest req) {
		if (!"demo".equals(id)) {
			throw ApiException.notFound("Unknown match.");
		}
		String action = req == null || req.action() == null ? "status" : req.action();
		if (!ACTIONS.contains(action)) {
			throw ApiException.badRequest("action: must be status or restart");
		}
		return new SimulateResponse("not_started", 0, 0, null);
	}

}
