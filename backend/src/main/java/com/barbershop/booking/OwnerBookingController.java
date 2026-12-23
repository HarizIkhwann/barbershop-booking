package com.barbershop.booking;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

import com.barbershop.booking.BookingRepository.Row;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Everything here needs the owner's login (see SecurityConfig). */
@RestController
class OwnerBookingController {

	record Booking(long id, String status, OffsetDateTime startsAt, OffsetDateTime endsAt, String serviceName,
			long barberId, String barberName, String customerName, String phone, String email, int priceSen,
			int depositSen) {
	}

	record Listing(LocalDate from, LocalDate to, boolean truncated, List<Booking> bookings) {
	}

	record Slots(List<OffsetDateTime> slots) {
	}

	record MoveRequest(@NotNull OffsetDateTime startsAt, @NotNull Long barberId) {
	}

	private final OwnerBookingService owner;

	OwnerBookingController(OwnerBookingService owner) {
		this.owner = owner;
	}

	/** Today and the 14 days after it, live bookings only, unless asked otherwise. */
	@GetMapping("/api/admin/bookings")
	Listing list(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
			@RequestParam(required = false) Long barberId, @RequestParam(required = false) List<String> status) {
		LocalDate first = from == null ? owner.today() : from;
		LocalDate last = to == null ? first.plusDays(14) : to;
		var found = owner.list(first, last, barberId, status);
		return new Listing(first, last, found.truncated(), found.rows().stream().map(OwnerBookingController::view).toList());
	}

	@GetMapping("/api/admin/bookings/{id}/slots")
	Slots slots(@PathVariable long id, @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
			@RequestParam long barberId) {
		return new Slots(owner.slots(id, date, barberId));
	}

	@PostMapping("/api/admin/bookings/{id}/move")
	Booking move(@PathVariable long id, @Valid @RequestBody MoveRequest request) {
		return view(owner.move(id, request.startsAt(), request.barberId()));
	}

	@ExceptionHandler(MoveRefused.class)
	@ResponseStatus(HttpStatus.UNPROCESSABLE_CONTENT)
	Map<String, String> refused(MoveRefused refusal) {
		return Map.of("code", refusal.code());
	}

	@ExceptionHandler(SlotTaken.class)
	@ResponseStatus(HttpStatus.CONFLICT)
	Map<String, String> slotTaken() {
		return Map.of("code", "slot_taken");
	}

	private static Booking view(Row row) {
		return new Booking(row.id(), row.status(), row.startsAt(), row.endsAt(), row.serviceName(), row.barberId(),
				row.barberName(), row.customerName(), row.phone(), row.email(), row.priceSen(), row.depositSen());
	}

}
