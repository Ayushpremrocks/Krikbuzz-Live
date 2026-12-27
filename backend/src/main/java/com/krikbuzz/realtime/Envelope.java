package com.krikbuzz.realtime;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A match message as the hub sees it: its type, its ordering key ({@code seq} for balls,
 * {@code ballSeq} for the rest) and the JSON body without {@code ts}.
 */
record Envelope(String type, long seq, long ballSeq, int edition, String json) {

	boolean isBall() {
		return "ball".equals(type);
	}

	static Envelope parse(JsonMapper mapper, String json) {
		JsonNode n = mapper.readTree(json);
		return new Envelope(n.path("type").asString(""), n.path("seq").asLong(-1), n.path("ballSeq").asLong(-1),
				n.path("edition").asInt(-1), json);
	}

	/** The wire form: the same JSON with the send time appended as {@code ts}. */
	static String withTs(String json, long ts) {
		int end = json.lastIndexOf('}');
		boolean empty = json.substring(json.indexOf('{') + 1, end).isBlank();
		return json.substring(0, end) + (empty ? "" : ",") + "\"ts\":" + ts + "}";
	}

}
