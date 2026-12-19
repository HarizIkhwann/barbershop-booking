package com.barbershop.booking;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.List;

import com.barbershop.booking.TimeOffRepository.Clash;
import com.barbershop.booking.TimeOffRepository.Entry;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/** The owner's time off for barbers. */
@Service
class TimeOffService {

	static final int MAX_DAYS = 92;

	static final int MAX_UPCOMING = 100;

	static final int MAX_REASON = 200;

	/** Why time off was not saved, other than bad input. */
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

	/** Bookings are in the way. */
	static class BookingsInside extends RuntimeException {

		private final List<Clash> clashes;

		BookingsInside(List<Clash> clashes) {
			this.clashes = clashes;
		}

		List<Clash> clashes() {
			return clashes;
		}

	}

	private final TimeOffRepository repository;

	private final TransactionTemplate transaction;

	private final Clock clock;

	private final boolean demo;

	TimeOffService(TimeOffRepository repository, TransactionTemplate transaction, Clock clock,
			@Value("${app.demo}") boolean demo) {
		this.repository = repository;
		this.transaction = transaction;
		this.clock = clock;
		this.demo = demo;
	}

	List<Entry> upcoming(Long barberId) {
		return repository.upcoming(OffsetDateTime.now(clock), barberId).stream().map(this::inShopTime).toList();
	}

	/** True when the entry runs from shop midnight to shop midnight, so the page can say "all day". */
	boolean allDay(Entry entry) {
		return entry.startsAt().toLocalTime().equals(LocalTime.MIDNIGHT)
				&& entry.endsAt().toLocalTime().equals(LocalTime.MIDNIGHT);
	}

	/** Customers of clashing bookings, masked on the demo like everywhere else. */
	Clash shown(Clash clash) {
		return new Clash(clash.id(), clash.status(), inShop(clash.startsAt()), inShop(clash.endsAt()),
				clash.serviceName(), demo ? Masking.shortName(clash.customerName()) : clash.customerName(),
				demo ? Masking.lastDigits(clash.phone()) : clash.phone());
	}

	/** Without times it is whole days from {@code fromDate} to {@code toDate}; with times, hours on one day. */
	Entry add(long barberId, LocalDate fromDate, LocalDate toDate, LocalTime startTime, LocalTime endTime,
			String reason) {
		if ((startTime == null) != (endTime == null)) {
			throw bad("Give both a start time and an end time, or neither");
		}
		if (toDate.isBefore(fromDate)) {
			throw bad("The last day is before the first day");
		}
		OffsetDateTime from;
		OffsetDateTime to;
		if (startTime == null) {
			from = at(fromDate, LocalTime.MIDNIGHT);
			to = at(toDate.plusDays(1), LocalTime.MIDNIGHT);
		}
		else {
			if (!fromDate.equals(toDate)) {
				throw bad("Hours must be on a single day");
			}
			if (!endTime.isAfter(startTime)) {
				throw bad("The end time is not after the start time");
			}
			from = at(fromDate, startTime);
			to = at(toDate, endTime);
		}
		if (from.plusDays(MAX_DAYS).isBefore(to)) {
			throw bad("Choose at most " + MAX_DAYS + " days");
		}
		OffsetDateTime now = OffsetDateTime.now(clock);
		if (!to.isAfter(now)) {
			throw bad("That time has already passed");
		}
		String note = reason == null || reason.isBlank() ? null : reason.strip();
		if (note != null && note.length() > MAX_REASON) {
			throw bad("The reason is too long");
		}
		long id = transaction.execute(status -> {
			// The same lock holds and moves take shared, so no booking can be made into this time meanwhile.
			if (!repository.lockBarber(barberId)) {
				throw bad("No such barber");
			}
			if (repository.countUpcoming(now) >= MAX_UPCOMING) {
				throw new Refused("too_many");
			}
			if (repository.overlapsTimeOff(barberId, from, to)) {
				throw new Refused("time_off_overlaps");
			}
			List<Clash> clashes = repository.clashes(barberId, from, to, now);
			if (!clashes.isEmpty()) {
				throw new BookingsInside(clashes.stream().map(this::shown).toList());
			}
			return repository.insert(barberId, from, to, note);
		});
		return inShopTime(repository.find(id).orElseThrow());
	}

	void remove(long id) {
		if (!repository.delete(id, OffsetDateTime.now(clock))) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No such time off");
		}
	}

	private Entry inShopTime(Entry entry) {
		return new Entry(entry.id(), entry.barberId(), entry.barberName(), inShop(entry.startsAt()),
				inShop(entry.endsAt()), entry.reason());
	}

	private OffsetDateTime inShop(OffsetDateTime time) {
		return time.atZoneSameInstant(clock.getZone()).toOffsetDateTime();
	}

	private OffsetDateTime at(LocalDate date, LocalTime time) {
		return date.atTime(time).atZone(clock.getZone()).toOffsetDateTime();
	}

	private static ResponseStatusException bad(String message) {
		return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
	}

}
