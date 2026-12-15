package com.barbershop.booking;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.Optional;

import com.barbershop.booking.BookingRepository.Summary;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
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

	private final BookingService bookings;

	private final BookingRepository repository;

	private final Clock clock;

	BookingController(BookingService bookings, BookingRepository repository, Clock clock) {
		this.bookings = bookings;
		this.repository = repository;
		this.clock = clock;
	}

	/** Lets a repeated request be recognised: the browser sends the same key for the same booking. */
	private static final java.util.regex.Pattern REQUEST_KEY = java.util.regex.Pattern.compile("[A-Za-z0-9_-]{8,64}");

	@PostMapping("/api/bookings")
	@ResponseStatus(HttpStatus.CREATED)
	CheckoutResponse book(@Valid @RequestBody BookingRequest request,
			@RequestHeader(name = "Idempotency-Key", required = false) String requestKey) {
		if (requestKey != null && !REQUEST_KEY.matcher(requestKey).matches()) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Bad Idempotency-Key");
		}
		return new CheckoutResponse(bookings.book(new BookingService.NewBooking(request.serviceId(),
				request.barberId(), request.startsAt(), request.name(), request.phone(), request.email(),
				requestKey)));
	}

	@ExceptionHandler(BookingService.RequestInProgress.class)
	@ResponseStatus(HttpStatus.CONFLICT)
	Map<String, String> requestInProgress() {
		return Map.of("code", "in_progress");
	}

	@ExceptionHandler(BookingService.KeyReused.class)
	@ResponseStatus(HttpStatus.UNPROCESSABLE_ENTITY)
	Map<String, String> keyReused() {
		return Map.of("code", "key_reused");
	}

	@ExceptionHandler(BookingService.TooManyUnpaidHolds.class)
	@ResponseStatus(HttpStatus.TOO_MANY_REQUESTS)
	Map<String, String> tooManyUnpaidHolds() {
		return Map.of("code", "unpaid_holds");
	}

	/** For the page Stripe returns to. It only reads: the webhook decides whether a booking is paid. */
	@GetMapping("/api/bookings/status")
	Summary status(@RequestParam String sessionId) {
		return inShopTime(repository.summaryByPaymentSession(sessionId));
	}

	@GetMapping("/api/manage/{token}")
	Summary manage(@PathVariable String token) {
		return inShopTime(repository.summaryByManageToken(ManageTokens.hash(token)));
	}

	private Summary inShopTime(Optional<Summary> found) {
		Summary summary = found.orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No such booking"));
		return new Summary(summary.status(), summary.serviceName(), summary.barberName(),
				summary.startsAt().atZoneSameInstant(clock.getZone()).toOffsetDateTime());
	}

}
