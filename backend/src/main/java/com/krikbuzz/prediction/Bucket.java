package com.krikbuzz.prediction;

import java.util.Arrays;
import java.util.Optional;

/** The contract's run buckets for an over, in order, with the scoring rule. */
public enum Bucket {

	LOW("0-5"), MID("6-10"), HIGH("11+");

	public static final int EXACT_POINTS = 10;
	public static final int ADJACENT_POINTS = 3;

	private final String wire;

	Bucket(String wire) {
		this.wire = wire;
	}

	public String wire() {
		return wire;
	}

	/** All runs in the over count, extras included. */
	public static Bucket of(int runs) {
		if (runs < 0) {
			throw new IllegalArgumentException("runs: " + runs);
		}
		return runs <= 5 ? LOW : runs <= 10 ? MID : HIGH;
	}

	public static Optional<Bucket> parse(String wire) {
		return Arrays.stream(values()).filter(b -> b.wire.equals(wire)).findFirst();
	}

	/** 10 for the exact bucket, 3 for the one next to it, otherwise 0. */
	public static int points(Bucket predicted, Bucket actual) {
		int distance = Math.abs(predicted.ordinal() - actual.ordinal());
		return distance == 0 ? EXACT_POINTS : distance == 1 ? ADJACENT_POINTS : 0;
	}

}
