package com.krikbuzz.ask;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletRequest;

/** {@code POST /api/matches/:id/ask}: public, rate limited per client IP. */
@RestController
class AskController {

	record AskRequest(String question) {
	}

	private final AskService service;

	AskController(AskService service) {
		this.service = service;
	}

	@PostMapping("/api/matches/{id}/ask")
	AskService.Answer ask(@PathVariable String id, @RequestBody(required = false) AskRequest body,
			HttpServletRequest request) {
		// forward-headers-strategy=framework: getRemoteAddr() is the client the proxy saw.
		return service.ask(id, body == null ? null : body.question(), request.getRemoteAddr());
	}

}
