package com.krikbuzz.match;

import java.util.Set;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.krikbuzz.common.ApiException;

/**
 * Admin-only simulator control (SecurityConfig enforces 401/403 before this runs). Works on
 * any instance: state comes from the database and Redis, and a restart is a Redis flag the
 * lease holder picks up on its next tick.
 */
@RestController
public class SimulateController {

	static final Set<String> ACTIONS = Set.of("status", "restart");

	public record SimulateRequest(String action) {
	}

	public record SimulateResponse(String status, int edition, long lastSeq, String leaseHolder) {
	}

	private final MatchRepository repo;
	private final SimulatorLease lease;
	private final Simulator simulator;

	public SimulateController(MatchRepository repo, SimulatorLease lease, Simulator simulator) {
		this.repo = repo;
		this.lease = lease;
		this.simulator = simulator;
	}

	@PostMapping("/api/matches/{id}/simulate")
	SimulateResponse simulate(@PathVariable String id, @RequestBody(required = false) SimulateRequest req) {
		if (!Simulator.MATCH.equals(id)) {
			throw ApiException.notFound("Unknown match.");
		}
		String action = req == null || req.action() == null ? "status" : req.action();
		if (!ACTIONS.contains(action)) {
			throw ApiException.badRequest("action: must be status or restart");
		}
		if ("restart".equals(action)) {
			simulator.requestRestart();
		}
		MatchRepository.MatchRow row = repo.match(id).orElseThrow();
		String holder = lease.holder(id);
		String status = holder == null ? "stopped" : "restart".equals(action) ? "restarting" : "running";
		return new SimulateResponse(status, row.currentEdition(), row.lastSeq(), holder);
	}

}
