package com.krikbuzz.common;

/** Parses the {@code since} parameter shared by REST balls and the WebSocket. */
public final class SinceParam {

	private SinceParam() {
	}

	/** Returns the parsed value, or -1 if it is not a non-negative integer. */
	public static long parse(String raw) {
		try {
			long value = Long.parseLong(raw);
			return value >= 0 ? value : -1;
		}
		catch (NumberFormatException ex) {
			return -1;
		}
	}

}
