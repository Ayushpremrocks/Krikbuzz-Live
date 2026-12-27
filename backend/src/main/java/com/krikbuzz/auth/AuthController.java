package com.krikbuzz.auth;

import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.krikbuzz.common.ApiException;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

@RestController
public class AuthController {

	private final AuthService auth;
	private final UserRepository users;

	public AuthController(AuthService auth, UserRepository users) {
		this.auth = auth;
		this.users = users;
	}

	/** Any extra field (such as {@code role}) is ignored: new accounts are always fans. */
	public record SignupRequest(
			@NotBlank @Email @Size(max = 254) String email,
			@NotNull @Size(min = 8, max = 72) String password,
			@NotBlank @Size(max = 40) String name) {
	}

	public record LoginRequest(@NotBlank String email, @NotNull String password) {
	}

	@PostMapping("/api/auth/signup")
	@ResponseStatus(HttpStatus.CREATED)
	AuthService.Session signup(@Valid @RequestBody SignupRequest req) {
		return auth.signup(req.email(), req.password(), req.name());
	}

	@PostMapping("/api/auth/login")
	AuthService.Session login(@Valid @RequestBody LoginRequest req) {
		return auth.login(req.email(), req.password());
	}

	/** The signed-in user, read fresh from the database. */
	@GetMapping("/api/me")
	Map<String, User.UserView> me(@AuthenticationPrincipal Jwt jwt) {
		User user = users.findById(Long.parseLong(jwt.getSubject()))
			.orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "unauthorized", "This account no longer exists."));
		return Map.of("user", user.view());
	}

}
