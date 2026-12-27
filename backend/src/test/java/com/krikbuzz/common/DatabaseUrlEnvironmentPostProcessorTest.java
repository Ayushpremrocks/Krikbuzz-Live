package com.krikbuzz.common;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.mock.env.MockEnvironment;

class DatabaseUrlEnvironmentPostProcessorTest {

	private final DatabaseUrlEnvironmentPostProcessor processor = new DatabaseUrlEnvironmentPostProcessor();

	@Test
	void convertsRenderStyleUrlWithPortToJdbcUserAndPassword() {
		Map<String, Object> props = DatabaseUrlEnvironmentPostProcessor
			.toJdbc("postgresql://krikbuzz:s3cret@dpg-abc123-a.singapore-postgres.render.com:5433/krikbuzz");

		assertThat(props).containsEntry("DB_URL",
				"jdbc:postgresql://dpg-abc123-a.singapore-postgres.render.com:5433/krikbuzz")
			.containsEntry("DB_USER", "krikbuzz")
			.containsEntry("DB_PASSWORD", "s3cret");
	}

	@Test
	void defaultsToPort5432WhenTheInternalUrlOmitsIt() {
		Map<String, Object> props = DatabaseUrlEnvironmentPostProcessor.toJdbc("postgres://u:p@dpg-abc123-a/db");

		assertThat(props).containsEntry("DB_URL", "jdbc:postgresql://dpg-abc123-a:5432/db");
	}

	@Test
	void decodesPercentEncodedCredentialsAndKeepsQueryParameters() {
		Map<String, Object> props = DatabaseUrlEnvironmentPostProcessor
			.toJdbc("postgresql://app%40x:p%3Aw%2Fd@host:5432/db?sslmode=require");

		assertThat(props).containsEntry("DB_URL", "jdbc:postgresql://host:5432/db?sslmode=require")
			.containsEntry("DB_USER", "app@x")
			.containsEntry("DB_PASSWORD", "p:w/d");
	}

	@Test
	void rejectsNonPostgresUrlsAndUrlsWithoutADatabase() {
		assertThatThrownBy(() -> DatabaseUrlEnvironmentPostProcessor.toJdbc("mysql://u:p@h/db"))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> DatabaseUrlEnvironmentPostProcessor.toJdbc("postgres://u:p@h"))
			.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void derivedValuesFeedTheDatasourcePlaceholders() {
		MockEnvironment env = new MockEnvironment().withProperty("DATABASE_URL", "postgres://u:p@h:6000/db");

		processor.postProcessEnvironment(env, new SpringApplication());

		assertThat(env.getProperty("DB_URL")).isEqualTo("jdbc:postgresql://h:6000/db");
		assertThat(env.getProperty("DB_USER")).isEqualTo("u");
		assertThat(env.getProperty("DB_PASSWORD")).isEqualTo("p");
	}

	@Test
	void explicitDbUrlWinsAndDatabaseUrlIsIgnored() {
		MockEnvironment env = new MockEnvironment().withProperty("DATABASE_URL", "postgres://u:p@h:6000/db")
			.withProperty("DB_URL", "jdbc:postgresql://explicit:5432/x");

		processor.postProcessEnvironment(env, new SpringApplication());

		assertThat(env.getProperty("DB_URL")).isEqualTo("jdbc:postgresql://explicit:5432/x");
		assertThat(env.getPropertySources().contains(DatabaseUrlEnvironmentPostProcessor.SOURCE_NAME)).isFalse();
	}

	@Test
	void noDatabaseUrlLeavesTheEnvironmentUntouched() {
		MockEnvironment env = new MockEnvironment();

		processor.postProcessEnvironment(env, new SpringApplication());

		assertThat(env.getPropertySources().contains(DatabaseUrlEnvironmentPostProcessor.SOURCE_NAME)).isFalse();
	}

}
