package com.krikbuzz.prediction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class BucketTest {

	@ParameterizedTest
	@CsvSource({ "0,0-5", "5,0-5", "6,6-10", "10,6-10", "11,11+", "36,11+" })
	void runsFallInTheContractBuckets(int runs, String wire) {
		assertThat(Bucket.of(runs).wire()).isEqualTo(wire);
	}

	@ParameterizedTest
	@CsvSource({ "0-5,0-5,10", "6-10,6-10,10", "11+,11+,10", "0-5,6-10,3", "6-10,0-5,3", "6-10,11+,3", "11+,6-10,3",
			"0-5,11+,0", "11+,0-5,0" })
	void exactScoresTenAdjacentThreeOtherwiseZero(String predicted, String actual, int points) {
		assertThat(Bucket.points(Bucket.parse(predicted).orElseThrow(), Bucket.parse(actual).orElseThrow()))
			.isEqualTo(points);
	}

	@Test
	void onlyTheExactContractStringsParse() {
		assertThat(Bucket.parse("6-10")).contains(Bucket.MID);
		for (String bad : new String[] { "5-10", "11", "11 +", "0 - 5", "", "6-10 " }) {
			assertThat(Bucket.parse(bad)).as(bad).isEmpty();
		}
		assertThatThrownBy(() -> Bucket.of(-1)).isInstanceOf(IllegalArgumentException.class);
	}

}
