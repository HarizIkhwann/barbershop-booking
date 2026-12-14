package com.barbershop.availability;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

import com.barbershop.availability.SlotCalculator.BarberDay;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
class AvailabilityController {

	/** The last bookable date is this many days after today. */
	private static final int BOOKING_WINDOW_DAYS = 14;

	record AvailabilityResponse(List<OffsetDateTime> slots) {
	}

	private final AvailabilityRepository repository;

	private final Clock clock;

	AvailabilityController(AvailabilityRepository repository, Clock clock) {
		this.repository = repository;
		this.clock = clock;
	}

	/** Leaving out {@code barberId} means any barber. */
	@GetMapping("/api/availability")
	@Transactional(readOnly = true)
	AvailabilityResponse availability(@RequestParam long serviceId,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
			@RequestParam(required = false) Long barberId) {
		LocalDate today = LocalDate.now(clock);
		if (date.isBefore(today) || date.isAfter(today.plusDays(BOOKING_WINDOW_DAYS))) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Date is outside the booking window");
		}
		Duration duration = repository.activeServiceMinutes(serviceId)
				.map(Duration::ofMinutes)
				.orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No such service"));
		List<Long> barbers = repository.activeBarberIds();
		if (barberId != null) {
			if (!barbers.contains(barberId)) {
				throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No such barber");
			}
			barbers = List.of(barberId);
		}

		var zone = clock.getZone();
		var now = OffsetDateTime.now(clock);
		var shifts = repository.shifts(date.getDayOfWeek().getValue());
		var busy = repository.busy(date.atStartOfDay(zone).toOffsetDateTime(),
				date.plusDays(1).atStartOfDay(zone).toOffsetDateTime(), now);
		var days = barbers.stream()
				.map(id -> new BarberDay(shifts.getOrDefault(id, List.of()), busy.getOrDefault(id, List.of())))
				.toList();
		return new AvailabilityResponse(SlotCalculator.freeStarts(date, zone, duration, now.toInstant(), days));
	}

}
