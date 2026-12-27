package com.krikbuzz.ask;

/**
 * A validated tool choice. {@code innings} is 1, 2 or null (the tool's default); {@code over}
 * is 1-20 or null; {@code player} is the name as asked (resolved against the squads later);
 * {@code reason} only for {@link AskTool#CANNOT_ANSWER}.
 */
public record AskQuery(AskTool tool, Integer innings, Integer over, String player, Refusal reason) {

	public enum Refusal {
		PREDICTION, OPINION, OTHER_MATCH, OFF_TOPIC, UNKNOWN
	}

	public static AskQuery of(AskTool tool) {
		return new AskQuery(tool, null, null, null, null);
	}

	public static AskQuery refuse(Refusal reason) {
		return new AskQuery(AskTool.CANNOT_ANSWER, null, null, null, reason);
	}

	public AskQuery withInnings(Integer value) {
		return new AskQuery(tool, value, over, player, reason);
	}

}
