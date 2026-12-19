package com.barbershop.booking;

import java.time.Clock;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.List;

import com.barbershop.booking.BookingRepository.Shift;

import org.springframework.stereotype.Component;

/**
 * Whether a barber is on and works at the time. Holds and moves ask it under the barber's lock, so the owner
 * changing hours or turning a barber off cannot miss a booking made at the same instant.
 */
@Component
class ShiftGuard {

	private final BookingRepository repository;

	private final Clock clock;

	ShiftGuard(BookingRepository repository, Clock clock) {
		this.repository = repository;
		this.clock = clock;
	}

	boolean works(long barberId, OffsetDateTime from, OffsetDateTime to) {
		if (!repository.barberActive(barberId)) {
			return false;
		}
		var start = from.atZoneSameInstant(clock.getZone());
		var end = to.atZoneSameInstant(clock.getZone());
		return fits(repository.shifts(barberId, start.getDayOfWeek().getValue()), start.toLocalDate().equals(end.toLocalDate()),
				start.toLocalTime(), end.toLocalTime());
	}

	/** True when the times lie within one shift, on one day. */
	static boolean fits(List<Shift> shifts, boolean oneDay, LocalTime start, LocalTime end) {
		return oneDay && shifts.stream().anyMatch(shift -> !start.isBefore(shift.start()) && !end.isAfter(shift.end()));
	}

}
