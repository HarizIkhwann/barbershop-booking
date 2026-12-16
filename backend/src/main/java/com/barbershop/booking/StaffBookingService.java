package com.barbershop.booking;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.List;

import com.barbershop.booking.BookingRepository.Visit;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/** A barber's day: what is booked, and marking each visit completed or no-show. */
@Service
class StaffBookingService {

	/** Why a booking cannot be closed. */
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

	private static final List<String> OUTCOMES = List.of("COMPLETED", "NO_SHOW");

	/** Marks sample bookings, so they are made once a day. No real address can end like this. */
	private static final String SAMPLE_DOMAIN = "sample.invalid";

	private static final List<String> SAMPLE_NAMES = List.of("Aina Rahman", "Daniel Lee", "Kumar Raj");

	private final BookingRepository repository;

	private final TransactionTemplate transaction;

	private final Clock clock;

	private final boolean demo;

	StaffBookingService(BookingRepository repository, TransactionTemplate transaction, Clock clock,
			@Value("${app.demo}") boolean demo) {
		this.repository = repository;
		this.transaction = transaction;
		this.clock = clock;
		this.demo = demo;
	}

	List<Visit> day(long barberId, LocalDate date) {
		if (demo) {
			transaction.executeWithoutResult(status -> addSamples(barberId));
		}
		return repository.visits(barberId, startOf(date), startOf(date.plusDays(1))).stream().map(this::shown).toList();
	}

	/** Asking for the status a booking already has changes nothing. */
	Visit close(long barberId, long bookingId, String outcome) {
		if (!OUTCOMES.contains(outcome)) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown status");
		}
		OffsetDateTime now = now();
		boolean closed = repository.close(bookingId, barberId, outcome, now, startOf(today()));
		Visit visit = repository.visit(bookingId, barberId)
			.orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No such booking"));
		if (!closed && !visit.status().equals(outcome)) {
			if (!visit.status().equals("CONFIRMED") && !OUTCOMES.contains(visit.status())) {
				throw new Refused("not_confirmed");
			}
			throw new Refused(visit.startsAt().isAfter(now) ? "not_started" : "final");
		}
		return shown(visit);
	}

	/** The outcomes a barber can choose for this booking right now. */
	List<String> actions(Visit visit) {
		if (visit.startsAt().isAfter(now())) {
			return List.of();
		}
		if (visit.status().equals("CONFIRMED")) {
			return OUTCOMES;
		}
		if (!OUTCOMES.contains(visit.status()) || visit.startsAt().isBefore(startOf(today()))) {
			return List.of();
		}
		return OUTCOMES.stream().filter(outcome -> !outcome.equals(visit.status())).toList();
	}

	/** Shop time, and on the demo without the details that would identify a customer. */
	private Visit shown(Visit visit) {
		return new Visit(visit.id(), visit.status(), inShopTime(visit.startsAt()), inShopTime(visit.endsAt()),
				visit.serviceName(), demo ? shortName(visit.customerName()) : visit.customerName(),
				demo ? lastDigits(visit.phone()) : visit.phone(), demo ? null : visit.email());
	}

	/** "Aina binti Rahman" becomes "Aina R." */
	private static String shortName(String name) {
		String[] words = name.strip().split("\\s+");
		return words.length == 1 ? words[0]
				: words[0] + " " + words[words.length - 1].substring(0, words[words.length - 1].offsetByCodePoints(0, 1))
						+ ".";
	}

	private static String lastDigits(String phone) {
		String digits = phone.replaceAll("\\D", "");
		return "•••••••" + digits.substring(Math.max(0, digits.length() - 3));
	}

	/**
	 * Gives a demo barber something to close: up to three finished visits, today if the shop has been open long
	 * enough, otherwise on the last working day. Only the past, so no time a customer could book is used up.
	 */
	private void addSamples(long barberId) {
		repository.lockSamples(barberId);
		var services = repository.activeServices();
		if (services.isEmpty()) {
			return;
		}
		OffsetDateTime now = now();
		for (int daysBack = 0; daysBack <= 7; daysBack++) {
			LocalDate day = today().minusDays(daysBack);
			if (repository.hasSamples(barberId, SAMPLE_DOMAIN, startOf(day), startOf(day.plusDays(1)))) {
				return;
			}
			int added = 0;
			for (var shift : repository.shifts(barberId, day.getDayOfWeek().getValue())) {
				OffsetDateTime end = at(day, shift.end());
				OffsetDateTime from = at(day, shift.start());
				while (added < SAMPLE_NAMES.size()) {
					var service = services.get(added % services.size());
					OffsetDateTime to = from.plusMinutes(service.durationMin());
					if (to.isAfter(end) || to.isAfter(now)) {
						break;
					}
					boolean inserted = repository.insertSample(barberId, service, SAMPLE_NAMES.get(added),
							"012-000 000" + (added + 1), "guest" + (added + 1) + "@" + SAMPLE_DOMAIN, from, to,
							ManageTokens.hash(ManageTokens.create()), BookingService.DEPOSIT_SEN);
					if (inserted) {
						added++;
						from = to;
					}
					else {
						from = from.plusMinutes(15);
					}
				}
			}
			if (added > 0) {
				return;
			}
		}
	}

	LocalDate today() {
		return LocalDate.now(clock);
	}

	private OffsetDateTime now() {
		return OffsetDateTime.now(clock);
	}

	private OffsetDateTime startOf(LocalDate date) {
		return at(date, LocalTime.MIDNIGHT);
	}

	private OffsetDateTime at(LocalDate date, LocalTime time) {
		return date.atTime(time).atZone(clock.getZone()).toOffsetDateTime();
	}

	private OffsetDateTime inShopTime(OffsetDateTime time) {
		return time.atZoneSameInstant(clock.getZone()).toOffsetDateTime();
	}

}
