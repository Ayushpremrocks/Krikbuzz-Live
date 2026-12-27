package com.krikbuzz.common;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.util.StringUtils;

/**
 * Hosts such as Render hand the database over as one {@code DATABASE_URL}
 * ({@code postgresql://user:pass@host:port/db}), while JDBC needs a {@code jdbc:} URL plus a
 * separate user and password. When {@code DATABASE_URL} is set and {@code DB_URL} is not, this
 * derives {@code DB_URL}, {@code DB_USER} and {@code DB_PASSWORD} from it. The derived values
 * have the lowest precedence, so explicitly set variables always win.
 */
public class DatabaseUrlEnvironmentPostProcessor implements EnvironmentPostProcessor {

	static final String SOURCE_NAME = "krikbuzzDatabaseUrl";

	@Override
	public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
		String databaseUrl = environment.getProperty("DATABASE_URL");
		if (!StringUtils.hasText(databaseUrl) || StringUtils.hasText(environment.getProperty("DB_URL"))) {
			return;
		}
		environment.getPropertySources().addLast(new MapPropertySource(SOURCE_NAME, toJdbc(databaseUrl)));
	}

	/** Converts {@code postgres[ql]://user:pass@host[:port]/db[?query]} to DB_URL, DB_USER, DB_PASSWORD. */
	static Map<String, Object> toJdbc(String databaseUrl) {
		URI uri = URI.create(databaseUrl.trim());
		String scheme = uri.getScheme();
		if (!"postgres".equals(scheme) && !"postgresql".equals(scheme)) {
			throw new IllegalArgumentException("DATABASE_URL must start with postgres:// or postgresql://");
		}
		if (uri.getHost() == null || uri.getPath() == null || uri.getPath().length() < 2) {
			throw new IllegalArgumentException("DATABASE_URL must include a host and a database name");
		}
		int port = uri.getPort() == -1 ? 5432 : uri.getPort();
		String jdbc = "jdbc:postgresql://" + uri.getHost() + ":" + port + uri.getRawPath()
				+ (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery());

		Map<String, Object> props = new LinkedHashMap<>();
		props.put("DB_URL", jdbc);
		String userInfo = uri.getRawUserInfo();
		if (userInfo != null) {
			int colon = userInfo.indexOf(':');
			props.put("DB_USER", decode(colon < 0 ? userInfo : userInfo.substring(0, colon)));
			if (colon >= 0) {
				props.put("DB_PASSWORD", decode(userInfo.substring(colon + 1)));
			}
		}
		return props;
	}

	private static String decode(String s) {
		return URLDecoder.decode(s, StandardCharsets.UTF_8);
	}

}
