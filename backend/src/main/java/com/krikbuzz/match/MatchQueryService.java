package com.krikbuzz.match;

import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Service;

/**
 * Read side for any instance (not only the simulator holder): rebuilds the current edition's
 * state from the database with the same pure reducer, cached until {@code last_seq} moves.
 */
@Service
public class MatchQueryService {

	public record Snapshot(MatchRepository.MatchRow match, MatchState state) {

		public boolean hasEdition() {
			return state != null;
		}
	}

	private final MatchRepository repo;
	private volatile Snapshot cached;

	public MatchQueryService(MatchRepository repo) {
		this.repo = repo;
	}

	public boolean exists(String matchId) {
		return Simulator.MATCH.equals(matchId);
	}

	public Optional<Snapshot> snapshot(String matchId) {
		if (!exists(matchId)) {
			return Optional.empty();
		}
		MatchRepository.MatchRow row = repo.match(matchId).orElseThrow();
		Snapshot current = cached;
		if (current != null && current.match().lastSeq() == row.lastSeq()
				&& current.match().currentEdition() == row.currentEdition()
				&& current.match().finished() == row.finished()) {
			return Optional.of(current);
		}
		MatchState state = null;
		if (row.currentEdition() > 0) {
			EditionSetup setup = repo.edition(matchId, row.currentEdition()).orElseThrow();
			state = MatchState.of(setup, repo.editionBalls(matchId, row.currentEdition()));
			if (!state.isComplete() && repo.editionResult(matchId, row.currentEdition()).isPresent()) {
				state.abandon();
			}
		}
		Snapshot fresh = new Snapshot(row, state);
		cached = fresh;
		return Optional.of(fresh);
	}

	public List<MatchRepository.StoredBall> ballsAfter(String matchId, long since) {
		return repo.ballsAfter(matchId, since);
	}

}
