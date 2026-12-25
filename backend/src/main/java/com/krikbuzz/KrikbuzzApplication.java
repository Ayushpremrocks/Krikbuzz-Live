package com.krikbuzz;

import java.time.Clock;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
@ConfigurationPropertiesScan
public class KrikbuzzApplication {

	public static void main(String[] args) {
		SpringApplication.run(KrikbuzzApplication.class, args);
	}

	/** Injected everywhere instead of calling Instant.now(), so tests can control time. */
	@Bean
	Clock clock() {
		return Clock.systemUTC();
	}

}
