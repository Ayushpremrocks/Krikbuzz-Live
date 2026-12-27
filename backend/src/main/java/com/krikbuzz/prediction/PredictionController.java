package com.krikbuzz.prediction;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.krikbuzz.common.ApiException;
import com.krikbuzz.match.MatchQueryService;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

@RestController
class PredictionController {

	record PredictionRequest(@NotNull @Min(1) @Max(2) Integer innings, @NotNull @Min(1) @Max(20) Integer over,
			@NotNull String bucket) {
	}

	record PredictionView(long id, int edition, int innings, int over, String bucket, String status, int points,
			Integer actualRuns, String createdAt) {

		static PredictionView of(PredictionRepository.Prediction p) {
			return new PredictionView(p.id(), p.edition(), p.innings(), p.over(), p.bucket(), p.status(), p.points(),
					p.actualRuns(), p.createdAt().toString());
		}
	}

	private final PredictionService predictions;
	private final LeaderboardService leaderboard;
	private final MatchQueryService matches;

	PredictionController(PredictionService predictions, LeaderboardService leaderboard, MatchQueryService matches) {
		this.predictions = predictions;
		this.leaderboard = leaderboard;
		this.matches = matches;
	}

	private static long userId(Jwt jwt) {
		return Long.parseLong(jwt.getSubject());
	}

	@PostMapping("/api/matches/{id}/predictions")
	@ResponseStatus(HttpStatus.CREATED)
	PredictionView predict(@PathVariable String id, @AuthenticationPrincipal Jwt jwt,
			@Valid @RequestBody PredictionRequest body) {
		Bucket bucket = Bucket.parse(body.bucket())
			.orElseThrow(() -> ApiException.badRequest("bucket: must be one of \"0-5\", \"6-10\", \"11+\""));
		return PredictionView.of(predictions.predict(userId(jwt), id, body.innings(), body.over(), bucket));
	}

	/** (+) The over to predict next, and the caller's pick for it if signed in. */
	@GetMapping("/api/matches/{id}/predictions/open")
	Map<String, Object> open(@PathVariable String id, @AuthenticationPrincipal Jwt jwt) {
		PredictionService.Open open = predictions.open(id, jwt == null ? null : userId(jwt));
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("edition", open.window().edition());
		body.put("innings", open.window().innings());
		body.put("over", open.window().over());
		body.put("ballsUntilLock", open.window().ballsUntilLock());
		body.put("available", open.window().available());
		body.put("myPrediction", open.mine().map(PredictionView::of).orElse(null));
		return body;
	}

	/** (+) The caller's latest 20 predictions, with their outcome. */
	@GetMapping("/api/matches/{id}/predictions")
	Map<String, List<PredictionView>> mine(@PathVariable String id, @AuthenticationPrincipal Jwt jwt) {
		return Map.of("predictions", predictions.recent(userId(jwt), id, 20).stream().map(PredictionView::of).toList());
	}

	@GetMapping("/api/matches/{id}/leaderboard")
	Map<String, List<PredictionRepository.LeaderRow>> leaderboard(@PathVariable String id) {
		if (!matches.exists(id)) {
			throw ApiException.notFound("Unknown match.");
		}
		return Map.of("leaderboard", leaderboard.top(id));
	}

}
