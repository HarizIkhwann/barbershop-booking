package com.barbershop.booking;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

import com.barbershop.availability.AvailabilityService;
import com.barbershop.booking.BookingRepository.Movable;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/** Moves a confirmed booking to another time, once, until 24 hours before it starts. Time only: nothing is paid. */
@Service
class RescheduleService {

	/** A booking is free to move until this long before it starts, exactly that long before included. */
	static final Duration NOTICE = Duration.ofHours(24);

	/** Why a move is refused. The code is what the page reads. */
	static class Refused extends RuntimeException {

		private final String code;

		Refused(String code) {
			super(code);
			this.code = code;
		}

		String code() {
			return code;
		}

	}

	/** Someone else took the new time first. */
	static class SlotTaken extends RuntimeException {
	}

	private final BookingRepository repository;

	private final AvailabilityService availability;

	private final TransactionTemplate transaction;

	private final Clock clock;

	RescheduleService(BookingRepository repository, AvailabilityService availability, TransactionTemplate transaction,
			Clock clock) {
		this.repository = repository;
		this.availability = availability;
		this.transaction = transaction;
		this.clock = clock;
	}

	/** True when the page may offer a move. */
	boolean canMove(Movable booking) {
		return refusal(booking) == null;
	}

	/** Free times for the booking's own service and barber. Its current time counts as free. */
	List<OffsetDateTime> slots(String token, LocalDate date) {
		Movable booking = repository.findByManageToken(ManageTokens.hash(token)).orElseThrow(RescheduleService::noBooking);
		String refusal = refusal(booking);
		if (refusal != null) {
			throw new Refused(refusal);
		}
		return availability.slots(booking.serviceId(), date, booking.barberId(), booking.id());
	}

	void move(String token, OffsetDateTime requested) {
		try {
			transaction.executeWithoutResult(status -> moveInTransaction(ManageTokens.hash(token), requested));
		}
		catch (DataIntegrityViolationException | PessimisticLockingFailureException ex) {
			// The database's no-overlap rule is the last line of defence against two moves into one time.
			throw new SlotTaken();
		}
	}

	private void moveInTransaction(String tokenHash, OffsetDateTime requested) {
		Movable booking = repository.lockByManageToken(tokenHash).orElseThrow(RescheduleService::noBooking);
		boolean sameTime = booking.startsAt().toInstant().equals(requested.toInstant());
		if (booking.rescheduledAt() != null && sameTime && booking.status().equals("CONFIRMED")) {
			return; // The same request again, after it worked: nothing to do.
		}
		String refusal = refusal(booking);
		if (refusal != null) {
			throw new Refused(refusal);
		}
		if (sameTime) {
			throw new Refused("not_available");
		}

		long minutes = Duration.between(booking.startsAt(), booking.endsAt()).toMinutes();
		OffsetDateTime to = requested.plusMinutes(minutes);
		// The database's no-overlap rule cannot read the clock, so holds that ran out must be marked first.
		repository.expireStaleHolds(booking.barberId(), OffsetDateTime.now(clock), requested, to);
		if (!isFree(booking, requested)) {
			// Someone else's booking or time off is in the way, or the time is not one the shop offers at all.
			throw repository.overlaps(booking.id(), booking.barberId(), requested, to) ? new SlotTaken()
					: new Refused("not_available");
		}
		repository.move(booking.id(), requested, to, OffsetDateTime.now(clock));
	}

	private boolean isFree(Movable booking, OffsetDateTime requested) {
		try {
			return availability.freeBarbers(booking.serviceId(), requested, booking.barberId(), booking.id())
					.contains(booking.barberId());
		}
		catch (ResponseStatusException ex) {
			return false; // Outside the 14 days, or the service or barber is no longer offered.
		}
	}

	/** The reason a booking cannot be moved now, or null when it can. */
	private String refusal(Movable booking) {
		if (!booking.status().equals("CONFIRMED")) {
			return "not_confirmed";
		}
		if (OffsetDateTime.now(clock).isAfter(booking.startsAt().minus(NOTICE))) {
			return "too_late";
		}
		return booking.rescheduledAt() != null ? "already_rescheduled" : null;
	}

	private static ResponseStatusException noBooking() {
		return new ResponseStatusException(HttpStatus.NOT_FOUND, "No such booking");
	}

}
