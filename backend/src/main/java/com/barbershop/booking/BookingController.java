package com.barbershop.booking;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Map;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
class BookingController {

	record BookingRequest(@NotNull Long serviceId, Long barberId, @NotNull OffsetDateTime startsAt,
			@NotBlank @Size(max = 100) String name, @NotNull @Pattern(regexp = "\\+?[0-9 -]{8,20}") String phone,
			@NotBlank @Email @Size(max = 254) String email) {
	}

	record CheckoutResponse(String checkoutUrl) {
	}

	/** No name, phone or email: whoever holds the link sees only the appointment. */
	record Summary(String status, String serviceName, String barberName, OffsetDateTime startsAt) {
	}

	private final BookingService bookings;

	private final JdbcClient jdbc;

	private final Clock clock;

	BookingController(BookingService bookings, JdbcClient jdbc, Clock clock) {
		this.bookings = bookings;
		this.jdbc = jdbc;
		this.clock = clock;
	}

	@PostMapping("/api/bookings")
	@ResponseStatus(HttpStatus.CREATED)
	CheckoutResponse book(@Valid @RequestBody BookingRequest request) {
		return new CheckoutResponse(bookings.book(new BookingService.NewBooking(request.serviceId(),
				request.barberId(), request.startsAt(), request.name(), request.phone(), request.email())));
	}

	@ExceptionHandler(BookingService.TooManyUnpaidHolds.class)
	@ResponseStatus(HttpStatus.TOO_MANY_REQUESTS)
	Map<String, String> tooManyUnpaidHolds() {
		return Map.of("code", "unpaid_holds");
	}

	/** For the page Stripe returns to. It only reads: the webhook decides whether a booking is paid. */
	@GetMapping("/api/bookings/status")
	Summary status(@RequestParam String sessionId) {
		return summary("b.id = (SELECT booking_id FROM payment WHERE stripe_session_id = :key)", sessionId);
	}

	@GetMapping("/api/manage/{token}")
	Summary manage(@PathVariable String token) {
		return summary("b.manage_token_hash = :key", ManageTokens.hash(token));
	}

	private Summary summary(String condition, String key) {
		return jdbc.sql("""
				SELECT b.status, s.name AS service, br.display_name AS barber, b.starts_at
				FROM booking b JOIN service s ON s.id = b.service_id JOIN barber br ON br.id = b.barber_id
				WHERE %s
				""".formatted(condition))
				.param("key", key)
				.query((rs, i) -> new Summary(rs.getString("status"), rs.getString("service"), rs.getString("barber"),
						rs.getObject("starts_at", OffsetDateTime.class)
								.atZoneSameInstant(clock.getZone())
								.toOffsetDateTime()))
				.optional()
				.orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No such booking"));
	}

}
