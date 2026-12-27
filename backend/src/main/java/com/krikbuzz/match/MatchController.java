package com.krikbuzz.match;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.krikbuzz.common.ApiException;
import com.krikbuzz.common.SinceParam;

import tools.jackson.databind.json.JsonMapper;

/** Public match reads: the list, the detail scorecard and balls since a seq. */
@RestController
public class MatchController {

	private final MatchQueryService matches;
	private final JsonMapper json;

	public MatchController(MatchQueryService matches, JsonMapper json) {
		this.matches = matches;
		this.json = json;
	}

	@GetMapping("/api/matches")
	Map<String, Object> list() {
		MatchQueryService.Snapshot s = matches.snapshot(Simulator.MATCH).orElseThrow();
		return Map.of("matches", List.of(summary(s)));
	}

	@GetMapping("/api/matches/{id}")
	Map<String, Object> detail(@PathVariable String id) {
		MatchQueryService.Snapshot s = matches.snapshot(id).orElseThrow(() -> ApiException.notFound("Unknown match."));
		Map<String, Object> body = summary(s);
		body.put("scorecard", s.hasEdition() ? Scorecard.of(s.state()) : null);
		return body;
	}

	/**
	 * Every retained ball after {@code since}, each exactly the WebSocket ball message plus
	 * {@code commentary} and {@code commentarySource} ({@code gemini}, {@code groq}, {@code template} or null). The stored payloads are spliced as raw JSON, not re-serialised.
	 */
	@GetMapping(value = "/api/matches/{id}/balls", produces = MediaType.APPLICATION_JSON_VALUE)
	ResponseEntity<String> balls(@PathVariable String id, @RequestParam(required = false) String since) {
		if (!matches.exists(id)) {
			throw ApiException.notFound("Unknown match.");
		}
		long from = 0;
		if (since != null) {
			from = SinceParam.parse(since);
			if (from < 0) {
				throw ApiException.badRequest("since: must be a non-negative integer");
			}
		}
		StringBuilder out = new StringBuilder("{\"balls\":[");
		boolean first = true;
		for (MatchRepository.StoredBall b : matches.ballsAfter(id, from)) {
			if (!first) {
				out.append(',');
			}
			first = false;
			String payload = b.payload();
			out.append(payload, 0, payload.lastIndexOf('}'))
				.append(",\"commentary\":")
				.append(json.writeValueAsString(b.commentary()))
				.append(",\"commentarySource\":")
				.append(json.writeValueAsString(b.commentarySource()))
				.append('}');
		}
		return ResponseEntity.ok(out.append("]}").toString());
	}

	private Map<String, Object> summary(MatchQueryService.Snapshot s) {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("id", s.match().id());
		m.put("title", s.match().title());
		m.put("status", "live");
		m.put("edition", s.match().currentEdition());
		m.put("lastSeq", s.match().lastSeq());
		if (!s.hasEdition()) {
			m.put("teams", null);
			m.put("score", null);
			return m;
		}
		MatchState state = s.state();
		m.put("teams", Map.of("home", state.setup().home().name(), "away", state.setup().away().name()));
		MatchState.Innings inn = state.current();
		Map<String, Object> score = new LinkedHashMap<>();
		score.put("innings", inn.number);
		score.put("battingTeam", inn.batting.name());
		score.put("runs", inn.runs);
		score.put("wickets", inn.wickets);
		score.put("overs", inn.overs());
		score.put("runRate", inn.runRate());
		score.put("target", state.target());
		m.put("score", score);
		m.put("result", state.result());
		List<Object> innings = new ArrayList<>();
		for (MatchState.Innings i : state.innings()) {
			innings.add(Map.of("innings", i.number, "team", i.batting.name(), "runs", i.runs, "wickets", i.wickets,
					"overs", i.overs()));
		}
		m.put("innings", innings);
		return m;
	}

}
