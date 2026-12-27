package com.krikbuzz.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * Creates the admin from ADMIN_EMAIL / ADMIN_PASSWORD at startup. Changing the env values and
 * restarting rotates the password. The hash is only rewritten when the password changed.
 */
@Component
public class AdminSeeder implements ApplicationRunner {

	private static final Logger log = LoggerFactory.getLogger(AdminSeeder.class);

	private final AuthProperties props;
	private final UserRepository users;
	private final PasswordEncoder passwords;

	public AdminSeeder(AuthProperties props, UserRepository users, PasswordEncoder passwords) {
		this.props = props;
		this.users = users;
		this.passwords = passwords;
	}

	@Override
	public void run(ApplicationArguments args) {
		seed();
	}

	void seed() {
		if (!StringUtils.hasText(props.adminEmail()) || !StringUtils.hasText(props.adminPassword())) {
			log.warn("ADMIN_EMAIL / ADMIN_PASSWORD not set: no admin account seeded");
			return;
		}
		AuthService.checkPasswordLength(props.adminPassword());
		String email = AuthService.normaliseEmail(props.adminEmail());
		String name = StringUtils.hasText(props.adminName()) ? AuthService.cleanName(props.adminName()) : "Admin";

		boolean current = users.findByEmail(email)
			.filter(u -> User.ADMIN.equals(u.role()) && name.equals(u.name()))
			.filter(u -> passwords.matches(props.adminPassword(), u.passwordHash()))
			.isPresent();
		if (!current) {
			users.upsertAdmin(email, passwords.encode(props.adminPassword()), name);
		}
		log.info("Admin account ready");
	}

}
