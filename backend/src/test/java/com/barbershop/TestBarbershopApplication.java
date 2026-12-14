package com.barbershop;

import org.springframework.boot.SpringApplication;

public class TestBarbershopApplication {

	public static void main(String[] args) {
		SpringApplication.from(BarbershopApplication::main).with(TestcontainersConfiguration.class).run(args);
	}

}
