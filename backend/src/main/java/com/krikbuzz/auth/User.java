package com.krikbuzz.auth;

/** A stored account. {@code role} is {@code fan} or {@code admin}. */
public record User(long id, String email, String passwordHash, String name, String role) {

	public static final String FAN = "fan";
	public static final String ADMIN = "admin";

	/** The public view returned by the API: never includes the password hash. */
	public UserView view() {
		return new UserView(id, email, name, role);
	}

	public record UserView(long id, String email, String name, String role) {
	}

}
