package com.barbershop;

import java.time.Clock;
import java.time.ZoneId;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The shop's clock. Inject it instead of calling {@code now()}, so tests can control time. */
@Configuration
class ClockConfig {

	@Bean
	Clock shopClock() {
		return Clock.system(ZoneId.of("Asia/Kuala_Lumpur"));
	}

}
