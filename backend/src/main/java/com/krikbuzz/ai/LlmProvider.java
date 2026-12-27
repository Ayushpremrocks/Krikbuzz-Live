package com.krikbuzz.ai;

import java.time.Duration;

/** One hosted model. Implementations do a single HTTP call and never retry. */
public interface LlmProvider {

	String name();

	boolean configured();

	LlmProperties.Provider settings();

	/** @throws LlmException or an I/O exception on any failure, including a timeout */
	LlmResponse call(LlmRequest request, Duration timeout) throws Exception;

}
