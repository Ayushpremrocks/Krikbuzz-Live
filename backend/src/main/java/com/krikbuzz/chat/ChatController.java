package com.krikbuzz.chat;

import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.krikbuzz.common.ApiException;

@RestController
class ChatController {

	/** {@code text} may be missing or of the wrong type: both are a 400 from the length check. */
	record ChatRequest(String text) {
	}

	record UserRef(long id, String name) {
	}

	record ChatView(long id, UserRef user, String text, String createdAt) {

		static ChatView of(ChatRepository.Message m) {
			return new ChatView(m.id(), new UserRef(m.userId(), m.userName()), m.text(), m.createdAt().toString());
		}
	}

	private final ChatService chat;

	ChatController(ChatService chat) {
		this.chat = chat;
	}

	@PostMapping("/api/matches/{id}/chat")
	@ResponseStatus(HttpStatus.CREATED)
	ChatView post(@PathVariable String id, @AuthenticationPrincipal Jwt jwt, @RequestBody(required = false) ChatRequest body) {
		String name = jwt.getClaimAsString("name");
		return ChatView.of(chat.post(id, Long.parseLong(jwt.getSubject()), name, body == null ? null : body.text()));
	}

	/** (+) Recent history, newest last. */
	@GetMapping("/api/matches/{id}/chat")
	Map<String, List<ChatView>> recent(@PathVariable String id, @RequestParam(required = false) String limit) {
		int n = 50;
		if (limit != null) {
			try {
				n = Integer.parseInt(limit);
			}
			catch (NumberFormatException ex) {
				n = -1;
			}
			if (n < 1 || n > 100) {
				throw ApiException.badRequest("limit: must be an integer from 1 to 100");
			}
		}
		return Map.of("messages", chat.recent(id, n).stream().map(ChatView::of).toList());
	}

}
