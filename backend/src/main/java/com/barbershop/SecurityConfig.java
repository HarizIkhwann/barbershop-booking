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
				// These use no login cookie (the secret link is the credential), so there is nothing for CSRF to abuse.
				.csrf(csrf -> csrf.ignoringRequestMatchers("/api/bookings", "/api/payments/stripe/webhook",
						"/api/manage/*/reschedule"))
				.authorizeHttpRequests(requests -> requests
						.requestMatchers(HttpMethod.GET, "/api/services", "/api/barbers", "/api/availability").permitAll()
						.requestMatchers(HttpMethod.GET, "/api/bookings/status", "/api/manage/*", "/api/manage/*/slots")
						.permitAll()
						// Guests are not logged in. Stripe proves who it is with a signature.
						.requestMatchers(HttpMethod.POST, "/api/bookings", "/api/payments/stripe/webhook",
								"/api/manage/*/reschedule")
						.permitAll()
						.requestMatchers(HttpMethod.GET, "/booking/*", "/manage/*").permitAll()
						// The React page and its files.
						.requestMatchers(HttpMethod.GET, "/", "/index.html", "/assets/**", "/*.svg").permitAll()
						// Spring forwards failed requests here; blocking it turns every error into 403.
						.requestMatchers("/error").permitAll()
						.anyRequest().authenticated())
				.build();
	}

}
