package com.krikbuzz.push;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.interfaces.ECPrivateKey;
import java.util.Arrays;

import org.junit.jupiter.api.Test;

/** RFC 8291 Appendix A: our encryption must reproduce the published bytes exactly. */
class WebPushCryptoTest {

	static final String PLAINTEXT = "V2hlbiBJIGdyb3cgdXAsIEkgd2FudCB0byBiZSBhIHdhdGVybWVsb24";
	static final String AS_PUBLIC = "BP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A8";
	static final String AS_PRIVATE = "yfWPiYE-n46HLnH0KqZOF1fJJU3MYrct3AELtAQ-oRw";
	static final String UA_PUBLIC = "BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcxaOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4";
	static final String UA_PRIVATE = "q1dXpw3UpT5VOmu_cf_v6ih07Aems3njxI-JWgLcM94";
	static final String SALT = "DGv6ra1nlYgDCS1FRnbzlw";
	static final String AUTH = "BTBZMqHH6r4Tts7J_aSIgg";
	static final String HEADER = "DGv6ra1nlYgDCS1FRnbzlwAAEABBBP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A8";
	static final String CIPHERTEXT = "8pfeW0KbunFT06SuDKoJH9Ql87S1QUrdirN6GcG7sFz1y1sqLgVi1VhjVkHsUoEsbI_0LpXMuGvnzQ";

	private static KeyPair asKeys() {
		return new KeyPair(P256.publicKey(P256.b64(AS_PUBLIC)), P256.privateKey(new BigInteger(1, P256.b64(AS_PRIVATE))));
	}

	@Test
	void encryptionReproducesTheRfc8291TestVector() {
		byte[] out = WebPushCrypto.encrypt(P256.b64(UA_PUBLIC), P256.b64(AUTH), P256.b64(PLAINTEXT), asKeys(),
				P256.b64(SALT));

		assertThat(P256.b64(out)).isEqualTo(P256.b64(WebPushCrypto.concat(P256.b64(HEADER), P256.b64(CIPHERTEXT))));
	}

	@Test
	void theSharedSecretMatchesTheVector() {
		byte[] secret = P256.ecdh((ECPrivateKey) asKeys().getPrivate(), P256.publicKey(P256.b64(UA_PUBLIC)));

		assertThat(P256.b64(secret)).isEqualTo("kyrL1jIIOHEzg3sM2ZWRHDRB62YACZhhSlknJ672kSs");
	}

	@Test
	void aPublicKeyIsDerivedFromItsPrivateScalar() {
		assertThat(P256.b64(P256.raw(P256.publicFromPrivate(new BigInteger(1, P256.b64(AS_PRIVATE))))))
			.isEqualTo(AS_PUBLIC);
		assertThat(P256.b64(P256.raw(P256.publicFromPrivate(new BigInteger(1, P256.b64(UA_PRIVATE))))))
			.isEqualTo(UA_PUBLIC);
	}

	@Test
	void eachMessageUsesAFreshSaltAndKey() {
		byte[] a = WebPushCrypto.encrypt(P256.b64(UA_PUBLIC), P256.b64(AUTH), "x".getBytes(StandardCharsets.UTF_8));
		byte[] b = WebPushCrypto.encrypt(P256.b64(UA_PUBLIC), P256.b64(AUTH), "x".getBytes(StandardCharsets.UTF_8));

		assertThat(Arrays.copyOf(a, 16)).isNotEqualTo(Arrays.copyOf(b, 16));
		assertThat(Arrays.copyOfRange(a, 21, 86)).isNotEqualTo(Arrays.copyOfRange(b, 21, 86));
	}

	@Test
	void aPointOffTheCurveIsRejected() {
		byte[] bad = P256.b64(UA_PUBLIC);
		bad[64] ^= 1;

		assertThatThrownBy(() -> P256.publicKey(bad)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> P256.publicKey(new byte[33])).isInstanceOf(IllegalArgumentException.class);
	}

}
