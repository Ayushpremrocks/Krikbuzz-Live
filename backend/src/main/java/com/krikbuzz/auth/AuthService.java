package com.krikbuzz.auth;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import com.krikbuzz.common.ApiException;

@Service
public class AuthService {

	/** BCrypt only uses the first 72 bytes; longer passwords would silently be truncated. */
	static final int MAX_PASSWORD_BYTES = 72;

	private final UserRepository users;
	private final PasswordEncoder passwords;
	private final JwtTokens tokens;
	/** Compared against when the email is unknown, so both failures take the same time. */
	private final String dummyHash;

	public AuthService(UserRepository users, PasswordEncoder passwords, JwtTokens tokens) {
		this.users = users;
		this.passwords = passwords;
		this.tokens = tokens;
		this.dummyHash = passwords.encode("timing-equaliser-not-a-real-password");
	}

	public record Session(String token, User.UserView user) {
	}

	/** Every new account is a fan; a client cannot choose its role. */
	public Session signup(String email, String password, String name) {
		checkPasswordLength(password);
		String cleanName = cleanName(name);
		try {
			User user = users.insert(normaliseEmail(email), passwords.encode(password), cleanName, User.FAN);
			return session(user);
		}
		catch (DuplicateKeyException ex) {
			throw new ApiException(HttpStatus.CONFLICT, "conflict", "An account with this email already exists.");
		}
	}

	public Session login(String email, String password) {
		User user = users.findByEmail(normaliseEmail(email)).orElse(null);
		boolean ok = passwords.matches(password, user == null ? dummyHash : user.passwordHash());
		if (user == null || !ok) {
			throw new ApiException(HttpStatus.UNAUTHORIZED, "unauthorized", "Email or password is incorrect.");
		}
		return session(user);
	}

	private Session session(User user) {
		return new Session(tokens.issue(user), user.view());
	}

	static String normaliseEmail(String email) {
		return email.trim().toLowerCase(Locale.ROOT);
	}

	static void checkPasswordLength(String password) {
		if (password.getBytes(StandardCharsets.UTF_8).length > MAX_PASSWORD_BYTES) {
			throw ApiException.badRequest("password: must be at most " + MAX_PASSWORD_BYTES + " bytes");
		}
	}

	/** Trims, collapses whitespace and drops control characters. */
	static String cleanName(String name) {
		String clean = name.replaceAll("\\p{Cntrl}", "").replaceAll("\\s+", " ").trim();
		if (clean.isEmpty()) {
			throw ApiException.badRequest("name: must not be blank");
		}
		return clean;
	}

}
