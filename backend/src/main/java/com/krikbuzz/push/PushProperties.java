package com.krikbuzz.push;

import java.time.Duration;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Wicket push settings under {@code krikbuzz.push}.
 *
 * @param publicKey    VAPID public key (base64url, 65-byte point); blank to derive from the JWT secret
 * @param privateKey   VAPID private key (base64url, 32 bytes); set both or neither
 * @param subject      VAPID {@code sub} claim: a {@code mailto:} or {@code https:} contact for push services
 * @param ttl          how long a push service keeps an undelivered wicket alert
 * @param maxPerUser   subscriptions kept per user (newest win)
 * @param allowedHosts host suffixes of the browser push services we will POST to (no SSRF)
 * @param allowHttp    tests only: accept {@code http:} endpoints
 */
@ConfigurationProperties(prefix = "krikbuzz.push")
public record PushProperties(boolean enabled, String publicKey, String privateKey, String subject, Duration ttl,
		int maxPerUser, List<String> allowedHosts, boolean allowHttp) {
}
