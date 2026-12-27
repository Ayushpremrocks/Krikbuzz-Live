package com.krikbuzz.ai;

/** A provider call failed: HTTP error, bad payload or no usable answer. */
public class LlmException extends RuntimeException {

	private final int status;

	public LlmException(String message, int status) {
		super(message);
		this.status = status;
	}

	public LlmException(String message) {
		this(message, 0);
	}

	/** HTTP status, or 0 when the failure was not an HTTP error. */
	public int status() {
		return status;
	}

}
