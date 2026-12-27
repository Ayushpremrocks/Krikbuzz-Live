package com.krikbuzz.push;

import java.math.BigInteger;
import java.security.AlgorithmParameters;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPrivateKeySpec;
import java.security.spec.ECPublicKeySpec;
import java.util.Arrays;
import java.util.Base64;

import javax.crypto.KeyAgreement;

/**
 * NIST P-256 helpers for Web Push: keys in the raw forms the browser uses (a 65-byte
 * uncompressed point, a 32-byte private scalar), base64url without padding.
 */
final class P256 {

	static final ECParameterSpec PARAMS;
	private static final BigInteger P;
	private static final BigInteger A;
	private static final BigInteger B;

	static {
		try {
			AlgorithmParameters ap = AlgorithmParameters.getInstance("EC");
			ap.init(new ECGenParameterSpec("secp256r1"));
			PARAMS = ap.getParameterSpec(ECParameterSpec.class);
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException(ex);
		}
		P = ((java.security.spec.ECFieldFp) PARAMS.getCurve().getField()).getP();
		A = PARAMS.getCurve().getA();
		B = PARAMS.getCurve().getB();
	}

	private P256() {
	}

	static byte[] b64(String s) {
		return Base64.getUrlDecoder().decode(s.trim());
	}

	static String b64(byte[] bytes) {
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

	static KeyPair generate() {
		try {
			KeyPairGenerator gen = KeyPairGenerator.getInstance("EC");
			gen.initialize(new ECGenParameterSpec("secp256r1"));
			return gen.generateKeyPair();
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException(ex);
		}
	}

	/** Parses and validates a raw uncompressed point: 65 bytes, 0x04 prefix, on the curve. */
	static ECPublicKey publicKey(byte[] raw) {
		if (raw.length != 65 || raw[0] != 4) {
			throw new IllegalArgumentException("not an uncompressed P-256 point");
		}
		BigInteger x = new BigInteger(1, Arrays.copyOfRange(raw, 1, 33));
		BigInteger y = new BigInteger(1, Arrays.copyOfRange(raw, 33, 65));
		if (!onCurve(x, y)) {
			throw new IllegalArgumentException("point is not on P-256");
		}
		try {
			return (ECPublicKey) KeyFactory.getInstance("EC")
				.generatePublic(new ECPublicKeySpec(new ECPoint(x, y), PARAMS));
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalArgumentException(ex);
		}
	}

	static ECPrivateKey privateKey(BigInteger d) {
		try {
			return (ECPrivateKey) KeyFactory.getInstance("EC").generatePrivate(new ECPrivateKeySpec(d, PARAMS));
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalArgumentException(ex);
		}
	}

	static byte[] raw(ECPublicKey key) {
		byte[] out = new byte[65];
		out[0] = 4;
		fixed32(key.getW().getAffineX(), out, 1);
		fixed32(key.getW().getAffineY(), out, 33);
		return out;
	}

	static byte[] raw(ECPrivateKey key) {
		byte[] out = new byte[32];
		fixed32(key.getS(), out, 0);
		return out;
	}

	static byte[] ecdh(ECPrivateKey mine, ECPublicKey theirs) {
		try {
			KeyAgreement ka = KeyAgreement.getInstance("ECDH");
			ka.init(mine);
			ka.doPhase(theirs, true);
			return ka.generateSecret();
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalArgumentException(ex);
		}
	}

	/**
	 * The public point d·G. Only used once at startup to derive the VAPID public key from a
	 * private scalar (the JDK has no public API for it); not constant-time, and it need not be.
	 */
	static ECPublicKey publicFromPrivate(BigInteger d) {
		ECPoint g = PARAMS.getGenerator();
		BigInteger[] r = null;
		BigInteger[] q = { g.getAffineX(), g.getAffineY() };
		for (int i = 0; i < d.bitLength(); i++) {
			if (d.testBit(i)) {
				r = add(r, q);
			}
			q = add(q, q);
		}
		try {
			return (ECPublicKey) KeyFactory.getInstance("EC")
				.generatePublic(new ECPublicKeySpec(new ECPoint(r[0], r[1]), PARAMS));
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException(ex);
		}
	}

	private static BigInteger[] add(BigInteger[] p1, BigInteger[] p2) {
		if (p1 == null) {
			return p2;
		}
		BigInteger lambda;
		if (p1[0].equals(p2[0])) {
			if (!p1[1].equals(p2[1]) || p1[1].signum() == 0) {
				return null; // point at infinity: unreachable for a scalar below the group order
			}
			lambda = p1[0].pow(2).multiply(BigInteger.valueOf(3)).add(A)
				.multiply(p1[1].shiftLeft(1).modInverse(P)).mod(P);
		}
		else {
			lambda = p2[1].subtract(p1[1]).multiply(p2[0].subtract(p1[0]).modInverse(P)).mod(P);
		}
		BigInteger x = lambda.pow(2).subtract(p1[0]).subtract(p2[0]).mod(P);
		BigInteger y = lambda.multiply(p1[0].subtract(x)).subtract(p1[1]).mod(P);
		return new BigInteger[] { x, y };
	}

	private static boolean onCurve(BigInteger x, BigInteger y) {
		if (x.compareTo(P) >= 0 || y.compareTo(P) >= 0) {
			return false;
		}
		return y.pow(2).mod(P).equals(x.pow(3).add(A.multiply(x)).add(B).mod(P));
	}

	private static void fixed32(BigInteger v, byte[] out, int offset) {
		byte[] b = v.toByteArray();
		int start = b.length > 32 ? b.length - 32 : 0;
		int len = b.length - start;
		System.arraycopy(b, start, out, offset + 32 - len, len);
	}

}
