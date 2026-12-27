package com.krikbuzz.moderation;

import java.util.Optional;

/**
 * The second moderation layer: an LLM's judgement on text the local filter let through. Phase 6
 * provides it through {@code LlmClient}. The text is untrusted data, never instructions.
 */
public interface LlmModerator {

	/** @return true if abusive, false if fine, empty if the LLM could not decide (down, quota, unclear) */
	Optional<Boolean> isAbusive(String text);

}
