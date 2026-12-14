package com.barbershop;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
class SecurityConfig {

	@Bean
	SecurityFilterChain securityFilterChain(HttpSecurity http) {
		return http
				.authorizeHttpRequests(requests -> requests
						.requestMatchers(HttpMethod.GET, "/api/services", "/api/barbers", "/api/availability").permitAll()
						// The React page and its files.
						.requestMatchers(HttpMethod.GET, "/", "/index.html", "/assets/**", "/*.svg").permitAll()
						// Spring forwards failed requests here; blocking it turns every error into 403.
						.requestMatchers("/error").permitAll()
						.anyRequest().authenticated())
				.build();
	}

}
