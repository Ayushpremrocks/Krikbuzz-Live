package com.krikbuzz.match;

import org.springframework.stereotype.Component;

import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Builds the WebSocket messages for match events (docs/CONTRACT.md). The ball message is
 * stored verbatim as the ball's payload, so REST, replay and live all send the identical shape.
 * {@code ts} is added at send time by the hub. Only {@code ball} carries {@code seq}.
 */
@Component
public class BallMessages {

	private final JsonMapper json;

	public BallMessages(JsonMapper json) {
		this.json = json;
	}

	/** The ball message, from the state after the ball was applied. */
	public String ball(String matchId, Ball b, MatchState after) {
		MatchState.Innings inn = after.innings(b.innings());
		ObjectNode n = json.createObjectNode();
		n.put("type", "ball");
		n.put("seq", b.seq());
		n.put("matchId", matchId);
		n.put("edition", b.edition());
		n.put("innings", b.innings());
		n.put("over", b.over());
		n.put("ballInOver", b.ballInOver());
		n.put("overs", inn.overs());
		n.put("batter", b.batter());
		n.put("nonStriker", b.nonStriker());
		n.put("bowler", b.bowler());
		n.put("runsBat", b.runsBat());
		if (b.extraType() == null) {
			n.putNull("extras");
		}
		else {
			n.putObject("extras").put("type", b.extraType()).put("runs", b.extraRuns());
		}
		n.put("totalRuns", b.totalRuns());
		n.put("isLegal", b.isLegal());
		n.put("freeHit", b.freeHit());
		if (b.wicketKind() == null) {
			n.putNull("wicket");
		}
		else {
			ObjectNode w = n.putObject("wicket").put("kind", b.wicketKind()).put("playerOut", b.playerOut());
			if (b.fielder() == null) {
				w.putNull("fielder");
			}
			else {
				w.put("fielder", b.fielder());
			}
		}
		n.putObject("score")
			.put("runs", inn.runs)
			.put("wickets", inn.wickets)
			.put("legalBalls", inn.legalBalls)
			.put("overs", inn.overs())
			.put("runRate", inn.runRate());
		if (b.innings() == 2 && after.target() != null) {
			n.put("target", after.target());
		}
		else {
			n.putNull("target");
		}
		n.put("createdAt", b.createdAt());
		return json.writeValueAsString(n);
	}

	public String commentary(long ballSeq, String text, String source) {
		return json.writeValueAsString(json.createObjectNode().put("type", "commentary").put("ballSeq", ballSeq)
			.put("text", text).put("source", source));
	}

	public String editionStart(long ballSeq, EditionSetup setup) {
		Team batting = setup.battingTeam(1);
		ObjectNode n = json.createObjectNode().put("type", "match_event").put("kind", "edition_start")
			.put("edition", setup.edition()).put("ballSeq", ballSeq);
		n.putObject("teams").put("home", setup.home().name()).put("away", setup.away().name());
		n.put("battingFirst", batting.name());
		return json.writeValueAsString(n);
	}

	public String inningsEnd(long ballSeq, MatchState state, int innings) {
		MatchState.Innings inn = state.innings(innings);
		ObjectNode n = json.createObjectNode().put("type", "match_event").put("kind", "innings_end")
			.put("edition", state.setup().edition()).put("innings", innings).put("team", inn.batting.name())
			.put("runs", inn.runs).put("wickets", inn.wickets).put("overs", inn.overs()).put("ballSeq", ballSeq);
		if (innings == 1 && state.target() != null) {
			n.put("target", state.target());
		}
		return json.writeValueAsString(n);
	}

	/** {@code status} is {@code open} (fans may predict it) or {@code locked} (its first ball is bowled). */
	public String predictionWindow(long ballSeq, int edition, int innings, int over, String status) {
		return json.writeValueAsString(json.createObjectNode().put("type", "prediction_window").put("edition", edition)
			.put("innings", innings).put("over", over).put("status", status).put("ballSeq", ballSeq));
	}

	/** {@code bucket} is the bucket the over actually fell in. */
	public String predictionScored(long ballSeq, int edition, int innings, int over, int runs, String bucket) {
		return json.writeValueAsString(json.createObjectNode().put("type", "prediction_scored").put("edition", edition)
			.put("innings", innings).put("over", over).put("runs", runs).put("bucket", bucket).put("ballSeq", ballSeq));
	}

	/** G2: carries {@code ballSeq} (the innings' last ball), never {@code seq}. */
	public String inningsSummary(long ballSeq, int edition, int innings, String summary, java.util.List<String> highlights,
			String source) {
		ObjectNode n = json.createObjectNode().put("type", "innings_summary").put("edition", edition)
			.put("innings", innings).put("summary", summary).put("source", source).put("ballSeq", ballSeq);
		var h = n.putArray("highlights");
		highlights.forEach(h::add);
		return json.writeValueAsString(n);
	}

	public String result(long ballSeq, MatchState state) {
		return json.writeValueAsString(json.createObjectNode().put("type", "match_event").put("kind", "result")
			.put("edition", state.setup().edition()).put("result", state.result()).put("ballSeq", ballSeq));
	}

}
