package com.barbershop.availability;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class AvailabilityController {

	record AvailabilityResponse(List<OffsetDateTime> slots) {
	}

	private final AvailabilityService availability;

	AvailabilityController(AvailabilityService availability) {
		this.availability = availability;
	}

	/** Leaving out {@code barberId} means any barber. */
	@GetMapping("/api/availability")
	AvailabilityResponse availability(@RequestParam long serviceId,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
			@RequestParam(required = false) Long barberId) {
		return new AvailabilityResponse(availability.slots(serviceId, date, barberId));
	}

}
