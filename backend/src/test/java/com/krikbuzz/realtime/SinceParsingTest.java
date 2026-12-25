package com.krikbuzz.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class SinceParsingTest {

	@ParameterizedTest
	@CsvSource({ "0,0", "1,1", "9223372036854775807,9223372036854775807", "-1,-1", "abc,-1", "1.5,-1", "' 7',-1", "99999999999999999999,-1" })
	void acceptsOnlyNonNegativeIntegers(String raw, long expected) {
		assertThat(MatchWebSocketHandler.parseSince(raw)).isEqualTo(expected);
	}

}
