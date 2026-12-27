package com.krikbuzz.auth;

import java.util.List;
import java.util.Locale;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;

import com.krikbuzz.common.ApiError;

import tools.jackson.databind.json.JsonMapper;

/**
 * Stateless Bearer-token security. Match reads, /ws, Ask, health and the web app are public;
 * predictions, chat and /api/me need a token; simulate needs the admin role. Failures use the
 * contract's {error, message} body: 401 without a valid token, 403 with the wrong role.
 */
@Configuration
public class SecurityConfig {

	@Bean
	SecurityFilterChain api(HttpSecurity http, JwtTokens tokens, JsonMapper json) throws Exception {
		AuthenticationEntryPoint unauthorized = (req, res, ex) -> {
			res.setHeader(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
			write(res, 401, json, new ApiError("unauthorized", "Sign in to do this. Send Authorization: Bearer <token>."));
		};
		AccessDeniedHandler forbidden = (req, res, ex) -> write(res, 403, json,
				new ApiError("forbidden", "Your account is not allowed to do this."));

		http.csrf(csrf -> csrf.disable()) // Bearer tokens only, no cookies: CSRF does not apply.
			.httpBasic(b -> b.disable())
			.formLogin(f -> f.disable())
			.logout(l -> l.disable())
			.requestCache(c -> c.disable())
			.sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
			.authorizeHttpRequests(auth -> auth
				.requestMatchers(HttpMethod.POST, "/api/matches/*/simulate").hasRole("ADMIN")
				.requestMatchers(HttpMethod.POST, "/api/matches/*/predictions", "/api/matches/*/chat").authenticated()
				.requestMatchers(HttpMethod.GET, "/api/matches/*/predictions").authenticated()
				.requestMatchers("/api/me").authenticated()
				.requestMatchers("/api/push/subscriptions").authenticated()
				.anyRequest().permitAll())
			.oauth2ResourceServer(rs -> rs
				.jwt(jwt -> jwt.decoder(tokens.decoder()).jwtAuthenticationConverter(SecurityConfig::toAuthentication))
				.authenticationEntryPoint(unauthorized)
				.accessDeniedHandler(forbidden))
			.exceptionHandling(e -> e.authenticationEntryPoint(unauthorized).accessDeniedHandler(forbidden));
		return http.build();
	}

	/** Maps the {@code role} claim (fan/admin) to ROLE_FAN / ROLE_ADMIN. */
	static AbstractAuthenticationToken toAuthentication(Jwt jwt) {
		String role = jwt.getClaimAsString("role");
		List<SimpleGrantedAuthority> authorities = role == null ? List.of()
				: List.of(new SimpleGrantedAuthority("ROLE_" + role.toUpperCase(Locale.ROOT)));
		return new JwtAuthenticationToken(jwt, authorities, jwt.getSubject());
	}

	@Bean
	PasswordEncoder passwordEncoder() {
		return new BCryptPasswordEncoder();
	}

	private static void write(jakarta.servlet.http.HttpServletResponse res, int status, JsonMapper json, ApiError body)
			throws java.io.IOException {
		res.setStatus(status);
		res.setContentType(MediaType.APPLICATION_JSON_VALUE);
		res.getWriter().write(json.writeValueAsString(body));
	}

}
