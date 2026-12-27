package com.krikbuzz.ai;

import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** {@code GET /api/ai/status}: which providers are configured, breaker state, quota used. No secrets. */
@RestController
class AiStatusController {

	private final LlmClient llm;

	AiStatusController(LlmClient llm) {
		this.llm = llm;
	}

	@GetMapping("/api/ai/status")
	Map<String, Object> status() {
		return llm.statusView();
	}

}
