package com.krikbuzz.ai;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * LLM settings under {@code krikbuzz.llm}. Keys and model ids come from the environment; a
 * provider with a blank key is skipped, so the app runs on templates and the keyword router.
 *
 * @param reservedShare  share of each provider's minute and daily quota that only Ask and
 *                       moderation may use; commentary stops at the rest
 * @param commentaryBalls {@code highlights} (wickets, boundaries, extras, free hits, an over's
 *                       last ball) or {@code all}: which balls may use the LLM for commentary
 */
@ConfigurationProperties(prefix = "krikbuzz.llm")
public record LlmProperties(Provider gemini, Provider groq, double reservedShare, int breakerFailures,
		Duration breakerOpenFor, String commentaryBalls, Duration commentaryTimeout, Duration askTimeout) {

	/**
	 * @param thinkingLevel Gemini only: sent as generationConfig.thinkingConfig.thinkingLevel
	 *                      unless blank
	 */
	public record Provider(String apiKey, String model, String baseUrl, int rpm, int dailyCap, String thinkingLevel) {

		public boolean configured() {
			return apiKey != null && !apiKey.isBlank() && model != null && !model.isBlank();
		}
	}

}
