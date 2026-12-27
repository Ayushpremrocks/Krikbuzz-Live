package com.krikbuzz.push;

import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.krikbuzz.common.ApiException;

/** (+) Wicket alerts: the VAPID key is public; subscribing needs a fan's token. */
@RestController
class PushController {

	/** The browser's {@code PushSubscription.toJSON()}. */
	record SubscriptionRequest(String endpoint, Keys keys) {

		record Keys(String p256dh, String auth) {
		}
	}

	record EndpointRequest(String endpoint) {
	}

	private final PushService push;

	PushController(PushService push) {
		this.push = push;
	}

	@GetMapping("/api/push/key")
	Map<String, Object> key() {
		return push.enabled() ? Map.of("enabled", true, "publicKey", push.publicKey()) : Map.of("enabled", false);
	}

	@PostMapping("/api/push/subscriptions")
	@ResponseStatus(HttpStatus.CREATED)
	Map<String, Object> subscribe(@AuthenticationPrincipal Jwt jwt, @RequestBody(required = false) SubscriptionRequest body) {
		requireEnabled();
		if (body == null || body.keys() == null) {
			throw ApiException.badRequest("keys: required ({p256dh, auth})");
		}
		push.subscribe(userId(jwt), body.endpoint(), body.keys().p256dh(), body.keys().auth());
		return Map.of("subscribed", true);
	}

	/** Whether this browser's endpoint is subscribed for the signed-in fan. */
	@GetMapping("/api/push/subscriptions")
	Map<String, Object> status(@AuthenticationPrincipal Jwt jwt, @RequestParam(required = false) String endpoint) {
		return Map.of("subscribed", push.isSubscribed(userId(jwt), endpoint));
	}

	@DeleteMapping("/api/push/subscriptions")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void unsubscribe(@AuthenticationPrincipal Jwt jwt, @RequestBody(required = false) EndpointRequest body) {
		push.unsubscribe(userId(jwt), body == null ? null : body.endpoint());
	}

	private void requireEnabled() {
		if (!push.enabled()) {
			throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "push_disabled", "Wicket alerts are turned off");
		}
	}

	private static long userId(Jwt jwt) {
		return Long.parseLong(jwt.getSubject());
	}

}
