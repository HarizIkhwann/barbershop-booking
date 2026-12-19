package com.barbershop.booking;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;

import com.barbershop.availability.AvailabilityService;
import com.barbershop.booking.BookingRepository.Movable;
import com.barbershop.booking.BookingRepository.Row;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/** The owner's view of every barber's bookings, and moving one to another time or barber. */
@Service
class OwnerBookingService {

	private static final Logger log = LoggerFactory.getLogger(OwnerBookingService.class);

	/** At most this many rows come back. */
	static final int LIMIT = 200;

	static final int MAX_DAYS = 92;

	static final Set<String> STATUSES = Set.of("PENDING_PAYMENT", "CONFIRMED", "COMPLETED", "NO_SHOW", "EXPIRED");

	static final List<String> ACTIVE = List.of("PENDING_PAYMENT", "CONFIRMED");

	/** The bookings found, and whether there were more than the limit. */
	record Found(List<Row> rows, boolean truncated) {
	}

	private final BookingRepository repository;

	private final BookingMover mover;

	private final AvailabilityService availability;

	private final TransactionTemplate transaction;

	private final Clock clock;

	private final boolean demo;

	OwnerBookingService(BookingRepository repository, BookingMover mover, AvailabilityService availability,
			TransactionTemplate transaction, Clock clock, @Value("${app.demo}") boolean demo) {
		this.repository = repository;
		this.mover = mover;
		this.availability = availability;
		this.transaction = transaction;
		this.clock = clock;
		this.demo = demo;
	}

	LocalDate today() {
		return LocalDate.now(clock);
	}

	/** Both dates count. Without a status, only bookings that are still live. */
	Found list(LocalDate from, LocalDate to, Long barberId, List<String> statuses) {
		if (to.isBefore(from) || from.plusDays(MAX_DAYS).isBefore(to)) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose at most " + MAX_DAYS + " days");
		}
		List<String> wanted = statuses == null || statuses.isEmpty() ? ACTIVE : statuses;
		if (!STATUSES.containsAll(wanted)) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown status");
		}
		// Holds that ran out are still stored as pending until the expiry job runs.
		List<Row> rows = repository.rows(startOf(from), startOf(to.plusDays(1)), barberId, wanted, LIMIT);
		boolean truncated = rows.size() > LIMIT;
		return new Found(rows.stream().limit(LIMIT).map(this::shown).toList(), truncated);
	}

	/** Free times for the booking's own service with the chosen barber. Its current time counts as free. */
	List<OffsetDateTime> slots(long bookingId, LocalDate date, long barberId) {
		Movable booking = repository.findById(bookingId).orElseThrow(OwnerBookingService::noBooking);
		String refusal = refusal(booking);
		if (refusal != null) {
			throw new MoveRefused(refusal);
		}
		return availability.slots(booking.serviceId(), date, barberId, booking.id());
	}

	Row move(long bookingId, OffsetDateTime requested, long barberId) {
		try {
			transaction.executeWithoutResult(status -> moveInTransaction(bookingId, requested, barberId));
		}
		catch (DataIntegrityViolationException | PessimisticLockingFailureException ex) {
			// The database's no-overlap rule is the last line of defence against two moves into one time.
			throw new SlotTaken();
		}
		return shown(repository.row(bookingId).orElseThrow(OwnerBookingService::noBooking));
	}

	private void moveInTransaction(long bookingId, OffsetDateTime requested, long barberId) {
		Movable booking = repository.lockById(bookingId).orElseThrow(OwnerBookingService::noBooking);
		String refusal = refusal(booking);
		if (refusal != null) {
			throw new MoveRefused(refusal);
		}
		if (booking.barberId() == barberId && booking.startsAt().toInstant().equals(requested.toInstant())) {
			return; // Already there: nothing to write, so a repeated request is harmless.
		}
		mover.place(booking, barberId, requested, false);
		log.info("Owner moved booking {} from {} (barber {}) to {} (barber {})", bookingId, booking.startsAt(),
				booking.barberId(), requested, barberId);
	}

	/** The reason a booking cannot be moved now, or null when it can. */
	private String refusal(Movable booking) {
		if (!booking.status().equals("CONFIRMED")) {
			return "not_confirmed";
		}
		return booking.startsAt().toInstant().isAfter(clock.instant()) ? null : "already_started";
	}

	/** Shop time, and on the demo without the details that would identify a customer. */
	private Row shown(Row row) {
		var zone = clock.getZone();
		return new Row(row.id(), row.status(), row.startsAt().atZoneSameInstant(zone).toOffsetDateTime(),
				row.endsAt().atZoneSameInstant(zone).toOffsetDateTime(), row.serviceName(), row.barberId(),
				row.barberName(), demo ? Masking.shortName(row.customerName()) : row.customerName(),
				demo ? Masking.lastDigits(row.phone()) : row.phone(), demo ? null : row.email(), row.priceSen(),
				row.depositSen());
	}

	private OffsetDateTime startOf(LocalDate date) {
		return date.atTime(LocalTime.MIDNIGHT).atZone(clock.getZone()).toOffsetDateTime();
	}

	private static ResponseStatusException noBooking() {
		return new ResponseStatusException(HttpStatus.NOT_FOUND, "No such booking");
	}

}
