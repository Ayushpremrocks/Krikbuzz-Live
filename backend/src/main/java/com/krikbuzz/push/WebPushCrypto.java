package com.krikbuzz.push;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.SecureRandom;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * RFC 8291 message encryption ({@code Content-Encoding: aes128gcm}, RFC 8188) in one record.
 * The push service only relays the ciphertext; only the subscribed browser can read it.
 */
final class WebPushCrypto {

	static final int RECORD_SIZE = 4096;
	private static final SecureRandom RANDOM = new SecureRandom();

	private WebPushCrypto() {
	}

	static byte[] encrypt(byte[] uaPublic, byte[] authSecret, byte[] plaintext) {
		byte[] salt = new byte[16];
		RANDOM.nextBytes(salt);
		return encrypt(uaPublic, authSecret, plaintext, P256.generate(), salt);
	}

	/** Deterministic form, for the RFC 8291 test vector. */
	static byte[] encrypt(byte[] uaPublic, byte[] authSecret, byte[] plaintext, KeyPair asKeys, byte[] salt) {
		if (plaintext.length > RECORD_SIZE - 16 - 1 - 86) {
			throw new IllegalArgumentException("payload too large for one record");
		}
		ECPublicKey ua = P256.publicKey(uaPublic);
		byte[] asPublic = P256.raw((ECPublicKey) asKeys.getPublic());
		byte[] ecdhSecret = P256.ecdh((ECPrivateKey) asKeys.getPrivate(), ua);

		byte[] prkKey = hmac(authSecret, ecdhSecret);
		byte[] keyInfo = concat("WebPush: info\0".getBytes(StandardCharsets.US_ASCII), uaPublic, asPublic);
		byte[] ikm = hmac(prkKey, concat(keyInfo, new byte[] { 1 }));
		byte[] prk = hmac(salt, ikm);
		byte[] cek = Arrays.copyOf(hmac(prk, info("Content-Encoding: aes128gcm\0")), 16);
		byte[] nonce = Arrays.copyOf(hmac(prk, info("Content-Encoding: nonce\0")), 12);

		byte[] ciphertext;
		try {
			Cipher gcm = Cipher.getInstance("AES/GCM/NoPadding");
			gcm.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(cek, "AES"), new GCMParameterSpec(128, nonce));
			// 0x02 marks the last (and only) record; no extra padding.
			ciphertext = gcm.doFinal(concat(plaintext, new byte[] { 2 }));
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException(ex);
		}
		return ByteBuffer.allocate(16 + 4 + 1 + asPublic.length + ciphertext.length)
			.put(salt)
			.putInt(RECORD_SIZE)
			.put((byte) asPublic.length)
			.put(asPublic)
			.put(ciphertext)
			.array();
	}

	private static byte[] info(String label) {
		return concat(label.getBytes(StandardCharsets.US_ASCII), new byte[] { 1 });
	}

	static byte[] hmac(byte[] key, byte[] data) {
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(new SecretKeySpec(key, "HmacSHA256"));
			return mac.doFinal(data);
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException(ex);
		}
	}

	static byte[] concat(byte[]... parts) {
		int n = 0;
		for (byte[] p : parts) {
			n += p.length;
		}
		ByteBuffer buf = ByteBuffer.allocate(n);
		for (byte[] p : parts) {
			buf.put(p);
		}
		return buf.array();
	}

}
