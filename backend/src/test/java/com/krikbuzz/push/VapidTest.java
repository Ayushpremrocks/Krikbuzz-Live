package com.krikbuzz.push;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.krikbuzz.auth.AuthProperties;

class VapidTest {

	private static final AuthProperties AUTH = new AuthProperties("s".repeat(40), Duration.ofHours(1), null, null, null);

	private static PushProperties props(String pub, String priv) {
		return new PushProperties(true, pub, priv, "mailto:ops@example.com", Duration.ofSeconds(120), 5,
				List.of("fcm.googleapis.com"), false);
	}

	@Test
	void configuredKeysAreUsedWhenThePairMatches() {
		Vapid vapid = new Vapid(props(WebPushCryptoTest.AS_PUBLIC, WebPushCryptoTest.AS_PRIVATE), AUTH,
				Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));

		assertThat(vapid.publicKey()).isEqualTo(WebPushCryptoTest.AS_PUBLIC);
	}

	@Test
	void aMismatchedOrHalfConfiguredPairStopsStartup() {
		assertThatThrownBy(() -> new Vapid(props(WebPushCryptoTest.UA_PUBLIC, WebPushCryptoTest.AS_PRIVATE), AUTH,
				Clock.systemUTC())).hasMessageContaining("does not match");
		assertThatThrownBy(() -> new Vapid(props(WebPushCryptoTest.AS_PUBLIC, ""), AUTH, Clock.systemUTC()))
			.hasMessageContaining("both");
	}

	@Test
	void withoutKeysEveryInstanceDerivesTheSamePairFromTheJwtSecret() {
		Vapid a = new Vapid(props("", ""), AUTH, Clock.systemUTC());
		Vapid b = new Vapid(props(null, null), AUTH, Clock.systemUTC());

		assertThat(a.publicKey()).isEqualTo(b.publicKey());
		assertThat(P256.b64(a.publicKey())).hasSize(65);
	}

	@Test
	void aTokenIsReusedPerPushServiceAndRenewedAfterAnHour() {
		Instant[] now = { Instant.parse("2026-12-27T10:00:00Z") };
		Clock clock = new Clock() {
			public java.time.ZoneId getZone() {
				return ZoneOffset.UTC;
			}

			public Clock withZone(java.time.ZoneId zone) {
				return this;
			}

			public Instant instant() {
				return now[0];
			}
		};
		Vapid vapid = new Vapid(props("", ""), AUTH, clock);
		URI fcm = URI.create("https://fcm.googleapis.com/fcm/send/a");

		String first = vapid.authorization(fcm);
		assertThat(vapid.authorization(URI.create("https://fcm.googleapis.com/fcm/send/b"))).isEqualTo(first);
		assertThat(vapid.authorization(URI.create("https://updates.push.services.mozilla.com/wpush/v2/x")))
			.isNotEqualTo(first);
		now[0] = now[0].plus(Duration.ofMinutes(61));
		assertThat(vapid.authorization(fcm)).isNotEqualTo(first);
	}

}
