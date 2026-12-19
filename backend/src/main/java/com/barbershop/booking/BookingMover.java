package com.barbershop.booking;

import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;

import com.barbershop.availability.AvailabilityService;
import com.barbershop.booking.BookingRepository.Movable;

import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/**
 * The part of a move that a customer and the owner share: is the new time really free, and write it. Who may move,
 * and when, is decided by the caller.
 */
@Component
class BookingMover {

	private final BookingRepository repository;

	private final AvailabilityService availability;

	private final ShiftGuard shifts;

	private final Clock clock;

	BookingMover(BookingRepository repository, AvailabilityService availability, ShiftGuard shifts, Clock clock) {
		this.repository = repository;
		this.availability = availability;
		this.shifts = shifts;
		this.clock = clock;
	}

	/**
	 * Moves the booking to {@code requested} with the given barber. The caller holds the booking's row lock inside a
	 * transaction. {@code usesCustomersMove} marks the booking as moved, which is the customer's one free move.
	 */
	void place(Movable booking, long barberId, OffsetDateTime requested, boolean usesCustomersMove) {
		repository.lockBarberShared(barberId);
		if (!shifts.works(barberId, requested, requested.plus(Duration.between(booking.startsAt(), booking.endsAt())))) {
			throw new MoveRefused("not_available");
		}
		long minutes = Duration.between(booking.startsAt(), booking.endsAt()).toMinutes();
		OffsetDateTime to = requested.plusMinutes(minutes);
		// The database's no-overlap rule cannot read the clock, so holds that ran out must be marked first.
		repository.expireStaleHolds(barberId, OffsetDateTime.now(clock), requested, to);
		if (!isFree(booking, barberId, requested)) {
			// Someone else's booking or time off is in the way, or the time is not one the shop offers at all.
			throw repository.overlaps(booking.id(), barberId, requested, to) ? new SlotTaken()
					: new MoveRefused("not_available");
		}
		repository.move(booking.id(), barberId, requested, to, usesCustomersMove ? OffsetDateTime.now(clock) : null);
	}

	private boolean isFree(Movable booking, long barberId, OffsetDateTime requested) {
		try {
			return availability.freeBarbers(booking.serviceId(), requested, barberId, booking.id()).contains(barberId);
		}
		catch (ResponseStatusException ex) {
			return false; // Outside the 14 days, or the service or barber is no longer offered.
		}
	}

}
