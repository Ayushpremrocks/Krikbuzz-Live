package com.krikbuzz.summary;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import com.krikbuzz.common.ApiException;
import com.krikbuzz.match.MatchQueryService;

/**
 * {@code GET /api/matches/:id/summaries}: the current edition's innings summaries, plus the
 * previous edition's (its chase summary is otherwise gone one ball after the result).
 */
@RestController
class SummaryController {

	record SummaryView(int edition, int innings, long ballSeq, String summary, List<String> highlights, String source,
			String createdAt) {
	}

	private final MatchQueryService matches;
	private final SummaryRepository repo;

	SummaryController(MatchQueryService matches, SummaryRepository repo) {
		this.matches = matches;
		this.repo = repo;
	}

	@GetMapping("/api/matches/{id}/summaries")
	Map<String, List<SummaryView>> summaries(@PathVariable String id) {
		var snap = matches.snapshot(id).orElseThrow(() -> ApiException.notFound("Unknown match."));
		int current = snap.match().currentEdition();
		List<SummaryView> out = new ArrayList<>();
		for (int e = current; e >= Math.max(1, current - 1); e--) {
			repo.forEdition(id, e).reversed().forEach(s -> out.add(new SummaryView(s.edition(), s.innings(), s.ballSeq(),
					s.summary(), s.highlights(), s.source(), s.createdAt().toString())));
		}
		return Map.of("summaries", out);
	}

}
