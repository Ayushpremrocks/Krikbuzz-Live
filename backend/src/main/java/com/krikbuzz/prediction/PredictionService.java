package com.krikbuzz.prediction;

import java.time.Clock;
import java.util.List;
import java.util.Optional;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.krikbuzz.common.ApiException;
import com.krikbuzz.match.MatchQueryService;

/**
 * Making a prediction. The transaction first reads the {@code matches} row FOR SHARE: if a ball
 * transaction is writing, this waits for it, then sees whether the over's row (its lock) exists.
 * The unique constraint makes a second prediction for the same over impossible.
 */
@Service
public class PredictionService {

	private final PredictionRepository repo;
	private final MatchQueryService matches;
	private final TransactionTemplate tx;
	private final Clock clock;

	public PredictionService(PredictionRepository repo, MatchQueryService matches, TransactionTemplate tx,
			Clock clock) {
		this.repo = repo;
		this.matches = matches;
		this.tx = tx;
		this.clock = clock;
	}

	public record Open(PredictionWindow window, Optional<PredictionRepository.Prediction> mine) {
	}

	private static ApiException conflict(String message) {
		return new ApiException(HttpStatus.CONFLICT, "conflict", message);
	}

	public PredictionRepository.Prediction predict(long userId, String matchId, int innings, int over, Bucket bucket) {
		requireMatch(matchId);
		try {
			return tx.execute(status -> {
				PredictionRepository.EditionState ed = repo.lockForPrediction(matchId).orElseThrow();
				int edition;
				if (ed.finished()) {
					edition = ed.currentEdition() + 1; // the next edition starts with the next ball
				}
				else {
					edition = ed.currentEdition();
					if (innings <= ed.closedInnings()) {
						throw conflict(innings == 1 && ed.closedInnings() == 1
								? "Innings 1 is over: predict the chase, or the next edition once this one ends."
								: "Innings " + innings + " is over: its overs can no longer be predicted.");
					}
					if (repo.overStarted(matchId, edition, innings, over)) {
						throw conflict("Over " + over + " of innings " + innings + " has started: predictions are locked.");
					}
				}
				return repo.insert(userId, matchId, edition, innings, over, bucket, clock.instant());
			});
		}
		catch (DuplicateKeyException ex) {
			throw conflict("You already predicted over " + over + " of innings " + innings + ".");
		}
	}

	public Open open(String matchId, Long userId) {
		MatchQueryService.Snapshot s = matches.snapshot(matchId).orElseThrow(() -> ApiException.notFound("Unknown match."));
		PredictionWindow w = PredictionWindow.next(s.match().currentEdition(), s.state());
		Optional<PredictionRepository.Prediction> mine = userId == null ? Optional.empty()
				: repo.find(userId, matchId, w.edition(), w.innings(), w.over());
		return new Open(w, mine);
	}

	public List<PredictionRepository.Prediction> recent(long userId, String matchId, int limit) {
		requireMatch(matchId);
		return repo.recent(userId, matchId, limit);
	}

	private void requireMatch(String matchId) {
		if (!matches.exists(matchId)) {
			throw ApiException.notFound("Unknown match.");
		}
	}

}
