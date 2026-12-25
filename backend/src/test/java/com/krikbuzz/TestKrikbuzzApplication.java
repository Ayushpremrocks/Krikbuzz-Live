package com.krikbuzz;

import org.springframework.boot.SpringApplication;

public class TestKrikbuzzApplication {

	public static void main(String[] args) {
		SpringApplication.from(KrikbuzzApplication::main).with(TestcontainersConfiguration.class).run(args);
	}

}
