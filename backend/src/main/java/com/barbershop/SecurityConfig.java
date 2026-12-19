package com.barbershop;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;

import com.barbershop.staff.StaffPrincipal;

import jakarta.servlet.http.HttpServletResponse;

@Configuration
class SecurityConfig {

	@Bean
	PasswordEncoder passwordEncoder() {
		return new BCryptPasswordEncoder();
	}

	@Bean
	SecurityFilterChain securityFilterChain(HttpSecurity http) {
		return http
				// Staff log in with a session cookie, so CSRF protects them: the page sends the cookie's token back.
				// The paths ignored here use no login cookie (the secret link is the credential).
				.csrf(csrf -> csrf.spa().ignoringRequestMatchers("/api/bookings", "/api/payments/stripe/webhook",
						"/api/manage/*/reschedule"))
				.formLogin(login -> login.loginProcessingUrl("/api/staff/login")
						.usernameParameter("email")
						.successHandler((request, response, authentication) -> json(response, HttpStatus.OK,
								"{\"name\":\"%s\"}".formatted(jsonText(((StaffPrincipal) authentication.getPrincipal()).name()))))
						.failureHandler((request, response, failure) -> json(response, HttpStatus.UNAUTHORIZED,
								"{\"code\":\"bad_login\"}")))
				.logout(logout -> logout.logoutUrl("/api/staff/logout")
						.logoutSuccessHandler((request, response, authentication) -> response
								.setStatus(HttpStatus.NO_CONTENT.value())))
				// No redirect to a login page: the React page shows its own.
				.exceptionHandling(errors -> errors.authenticationEntryPoint((request, response, failure) -> {
					String path = request.getRequestURI().substring(request.getContextPath().length());
					if (path.startsWith("/api/staff/") || path.startsWith("/api/admin/")) {
						json(response, HttpStatus.UNAUTHORIZED, "{\"code\":\"unauthorized\"}");
					}
					else {
						response.sendError(HttpStatus.FORBIDDEN.value());
					}
				}))
				.authorizeHttpRequests(requests -> requests
						.requestMatchers(HttpMethod.GET, "/api/services", "/api/barbers", "/api/availability").permitAll()
						.requestMatchers(HttpMethod.GET, "/api/bookings/status", "/api/manage/*", "/api/manage/*/slots")
						.permitAll()
						// Guests are not logged in. Stripe proves who it is with a signature.
						.requestMatchers(HttpMethod.POST, "/api/bookings", "/api/payments/stripe/webhook",
								"/api/manage/*/reschedule")
						.permitAll()
						.requestMatchers(HttpMethod.GET, "/booking/*", "/manage/*", "/staff").permitAll()
						.requestMatchers(HttpMethod.GET, "/api/staff/demo").permitAll()
						// A barber's own day, or the owner's screens. Each is closed to the other.
							.requestMatchers(HttpMethod.GET, "/api/staff/me").hasAnyRole("BARBER", "ADMIN")
							.requestMatchers("/api/staff/**").hasRole("BARBER")
							.requestMatchers("/api/admin/**").hasRole("ADMIN")
						// The React page and its files.
						.requestMatchers(HttpMethod.GET, "/", "/index.html", "/assets/**", "/*.svg").permitAll()
						// Spring forwards failed requests here; blocking it turns every error into 403.
						.requestMatchers("/error").permitAll()
						.anyRequest().authenticated())
				.build();
	}

	private static void json(HttpServletResponse response, HttpStatus status, String body) throws java.io.IOException {
		response.setStatus(status.value());
		response.setContentType(MediaType.APPLICATION_JSON_VALUE);
		response.setCharacterEncoding("UTF-8");
		response.getWriter().write(body);
	}

	private static String jsonText(String text) {
		return text.replace("\\", "\\\\").replace("\"", "\\\"");
	}

}
