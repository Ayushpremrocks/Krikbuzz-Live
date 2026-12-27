package com.krikbuzz.push;

import java.math.BigInteger;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.Signature;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.time.Clock;
import java.util.Arrays;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Component;

import com.krikbuzz.auth.AuthProperties;

/**
 * VAPID (RFC 8292): proves to a push service that alerts come from the server the browser
 * subscribed to. The key pair comes from {@code VAPID_PUBLIC_KEY}/{@code VAPID_PRIVATE_KEY};
 * without them it is derived from {@code JWT_SECRET} by HKDF, so every instance agrees on it and
 * no extra secret is needed. Tokens are cached per push-service origin and renewed hourly.
 */
@Component
class Vapid {

	private static final long TOKEN_TTL_S = 12 * 3600;
	private static final long RENEW_AFTER_S = 3600;

	private final ECPrivateKey privateKey;
	private final String publicKey;
	private final String subject;
	private final Clock clock;
	private final ConcurrentHashMap<String, Token> tokens = new ConcurrentHashMap<>();

	private record Token(String header, long issuedAt) {
	}

	Vapid(PushProperties props, AuthProperties auth, Clock clock) {
		this.clock = clock;
		this.subject = props.subject();
		boolean hasPub = props.publicKey() != null && !props.publicKey().isBlank();
		boolean hasPriv = props.privateKey() != null && !props.privateKey().isBlank();
		if (hasPub != hasPriv) {
			throw new IllegalStateException("Set both VAPID_PUBLIC_KEY and VAPID_PRIVATE_KEY, or neither");
		}
		BigInteger d = hasPriv ? new BigInteger(1, P256.b64(props.privateKey())) : derive(auth.jwtSecret());
		this.privateKey = P256.privateKey(d);
		byte[] derivedPublic = P256.raw(P256.publicFromPrivate(d));
		if (hasPub && !Arrays.equals(P256.b64(props.publicKey()), derivedPublic)) {
			throw new IllegalStateException("VAPID_PUBLIC_KEY does not match VAPID_PRIVATE_KEY");
		}
		this.publicKey = P256.b64(derivedPublic);
	}

	/** HKDF-SHA256 (RFC 5869) of the JWT secret with its own label, reduced to a valid scalar. */
	static BigInteger derive(String secret) {
		byte[] prk = WebPushCrypto.hmac("krikbuzz-vapid-salt".getBytes(StandardCharsets.US_ASCII),
				secret.getBytes(StandardCharsets.UTF_8));
		byte[] okm = WebPushCrypto.hmac(prk,
				WebPushCrypto.concat("krikbuzz vapid p256 v1".getBytes(StandardCharsets.US_ASCII), new byte[] { 1 }));
		BigInteger n = P256.PARAMS.getOrder();
		return new BigInteger(1, okm).mod(n.subtract(BigInteger.ONE)).add(BigInteger.ONE);
	}

	String publicKey() {
		return publicKey;
	}

	/** The {@code Authorization} header value for a request to {@code endpoint}. */
	String authorization(URI endpoint) {
		String audience = endpoint.getScheme() + "://" + endpoint.getRawAuthority();
		long now = clock.instant().getEpochSecond();
		Token t = tokens.compute(audience, (k, old) -> old != null && now - old.issuedAt() < RENEW_AFTER_S ? old
				: new Token("vapid t=" + jwt(k, now) + ", k=" + publicKey, now));
		return t.header();
	}

	private String jwt(String audience, long now) {
		String header = P256.b64("{\"typ\":\"JWT\",\"alg\":\"ES256\"}".getBytes(StandardCharsets.UTF_8));
		String claims = P256.b64(("{\"aud\":\"" + audience + "\",\"exp\":" + (now + TOKEN_TTL_S) + ",\"sub\":\""
				+ subject + "\"}").getBytes(StandardCharsets.UTF_8));
		String signingInput = header + "." + claims;
		try {
			Signature es256 = Signature.getInstance("SHA256withECDSAinP1363Format");
			es256.initSign(privateKey);
			es256.update(signingInput.getBytes(StandardCharsets.US_ASCII));
			return signingInput + "." + P256.b64(es256.sign());
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException(ex);
		}
	}

	/** For tests: the public key as a JCA key. */
	ECPublicKey jcaPublicKey() {
		return P256.publicKey(P256.b64(publicKey));
	}

}
