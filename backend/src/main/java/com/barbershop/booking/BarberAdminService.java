package com.barbershop.booking;

import java.time.Clock;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import com.barbershop.booking.BarberAdminRepository.Barber;
import com.barbershop.booking.BarberAdminRepository.Shift;
import com.barbershop.booking.TimeOffRepository.Clash;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/** The owner's barbers: their logins, whether they are on, and their weekly hours. Nothing is deleted. */
@Service
class BarberAdminService {

	static final int MAX_NAME = 40;

	static final int MAX_EMAIL = 120;

	static final int MIN_PASSWORD = 8;

	/** BCrypt ignores everything after 72 bytes. */
	static final int MAX_PASSWORD = 72;

	static final int MAX_SHIFTS_PER_DAY = 3;

	/** Why a change was refused, other than bad input. */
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

	/** A day of the week with its shifts. A day with none is a day off. */
	record Day(int weekday, List<Span> shifts) {
	}

	record Span(LocalTime start, LocalTime end) {
	}

	/** A barber with the week's shifts. */
	record Listed(Barber barber, Map<Integer, List<Span>> week) {
	}

	private final BarberAdminRepository repository;

	private final TimeOffRepository timeOff;

	private final TimeOffService timeOffService;

	private final PasswordEncoder passwords;

	private final TransactionTemplate transaction;

	private final Clock clock;

	private final boolean demo;

	private final int maxBarbers;

	/** The barber login the demo publishes. Empty when none is. */
	private final String demoEmail;

	BarberAdminService(BarberAdminRepository repository, TimeOffRepository timeOff, TimeOffService timeOffService,
			PasswordEncoder passwords, TransactionTemplate transaction, Clock clock, @Value("${app.demo}") boolean demo,
			@Value("${app.limits.max-barbers}") int maxBarbers, @Value("${app.demo-login.email:}") String demoEmail) {
		this.repository = repository;
		this.timeOff = timeOff;
		this.timeOffService = timeOffService;
		this.passwords = passwords;
		this.transaction = transaction;
		this.clock = clock;
		this.demo = demo;
		this.maxBarbers = maxBarbers;
		this.demoEmail = demoEmail;
	}

	List<Listed> list() {
		List<Shift> shifts = repository.shifts();
		return repository.all().stream().map(barber -> listed(barber, shifts)).toList();
	}

	Listed get(long id) {
		return listed(repository.find(id).orElseThrow(BarberAdminService::noBarber), repository.shifts());
	}

	Listed add(String displayName, String email, String password) {
		String name = name(displayName);
		String address = email(email);
		String secret = password(password);
		try {
			long id = transaction.execute(status -> {
				if (repository.count() >= maxBarbers) {
					throw new Refused("too_many");
				}
				if (repository.emailTaken(address, -1)) {
					throw new Refused("email_taken");
				}
				return repository.insertBarber(repository.insertStaffUser(address, passwords.encode(secret)), name);
			});
			return get(id);
		}
		catch (DataIntegrityViolationException ex) {
			throw new Refused("email_taken");
		}
	}

	Listed change(long id, String displayName, String email, boolean active, String newPassword) {
		String name = name(displayName);
		String address = email(email);
		String secret = newPassword == null || newPassword.isEmpty() ? null : password(newPassword);
		try {
			transaction.executeWithoutResult(status -> {
				// The lock that holds and moves share, so nothing is booked with a barber being turned off.
				Barber barber = repository.lock(id).orElseThrow(BarberAdminService::noBarber);
				if (publishedLogin(barber) && (!address.equalsIgnoreCase(barber.email()) || secret != null
						|| (barber.active() && !active))) {
					throw new Refused("demo_login");
				}
				if (repository.emailTaken(address, barber.staffUserId())) {
					throw new Refused("email_taken");
				}
				if (barber.active() && !active) {
					if (demo && repository.countActive() <= 1) {
						throw new Refused("last_active");
					}
					List<Clash> live = liveBookings(id);
					if (!live.isEmpty()) {
						throw new TimeOffService.BookingsInside(live);
					}
				}
				repository.updateBarber(id, name, active);
				if (!address.equals(barber.email())) {
					repository.updateEmail(barber.staffUserId(), address);
				}
				if (secret != null) {
					repository.updatePassword(barber.staffUserId(), passwords.encode(secret));
				}
			});
		}
		catch (DataIntegrityViolationException ex) {
			throw new Refused("email_taken");
		}
		return get(id);
	}

	/** Every visitor to the demo can be the owner, so none of them may lock the others out of the login it shows. */
	private boolean publishedLogin(Barber barber) {
		return demo && barber.email().equalsIgnoreCase(demoEmail);
	}

	/** Replaces the barber's whole week. Refused while a booking would fall outside the new hours. */
	Listed setHours(long id, List<Day> days) {
		Map<Integer, List<Span>> week = week(days);
		transaction.executeWithoutResult(status -> {
			repository.lock(id).orElseThrow(BarberAdminService::noBarber);
			var zone = clock.getZone();
			List<Clash> outside = new ArrayList<>();
			for (Clash booking : liveBookings(id)) {
				var start = booking.startsAt().atZoneSameInstant(zone);
				var end = booking.endsAt().atZoneSameInstant(zone);
				List<BookingRepository.Shift> shifts = week.getOrDefault(start.getDayOfWeek().getValue(), List.of())
					.stream()
					.map(span -> new BookingRepository.Shift(span.start(), span.end()))
					.toList();
				if (!ShiftGuard.fits(shifts, start.toLocalDate().equals(end.toLocalDate()), start.toLocalTime(),
						end.toLocalTime())) {
					outside.add(booking);
				}
			}
			if (!outside.isEmpty()) {
				throw new TimeOffService.BookingsInside(outside);
			}
			repository.deleteShifts(id);
			week.forEach((weekday, spans) -> spans.forEach(span -> repository.insertShift(id, weekday, span.start(), span.end())));
		});
		return get(id);
	}

	private List<Clash> liveBookings(long barberId) {
		OffsetDateTime now = OffsetDateTime.now(clock);
		return timeOff.clashes(barberId, now, now.plusYears(1), now).stream().map(timeOffService::shown).toList();
	}

	private Listed listed(Barber barber, List<Shift> shifts) {
		Map<Integer, List<Span>> week = new TreeMap<>();
		shifts.stream()
			.filter(shift -> shift.barberId() == barber.id())
			.forEach(shift -> week.computeIfAbsent(shift.weekday(), day -> new ArrayList<>())
				.add(new Span(shift.start(), shift.end())));
		return new Listed(barber, week);
	}

	/** Checks the week and returns it by weekday, shifts in order. */
	private static Map<Integer, List<Span>> week(List<Day> days) {
		Map<Integer, List<Span>> week = new TreeMap<>();
		Set<Integer> seen = new HashSet<>();
		for (Day day : days) {
			if (day.weekday() < 1 || day.weekday() > 7 || !seen.add(day.weekday())) {
				throw bad("Each day from 1 (Monday) to 7 (Sunday) can be given once");
			}
			List<Span> shifts = day.shifts() == null ? List.of() : day.shifts();
			if (shifts.size() > MAX_SHIFTS_PER_DAY) {
				throw bad("A day can have at most " + MAX_SHIFTS_PER_DAY + " shifts");
			}
			List<Span> sorted = shifts.stream().sorted(Comparator.comparing(Span::start)).toList();
			for (int i = 0; i < sorted.size(); i++) {
				Span span = sorted.get(i);
				if (span.start() == null || span.end() == null || span.start().getMinute() % 15 != 0
						|| span.end().getMinute() % 15 != 0 || span.start().getSecond() != 0 || span.end().getSecond() != 0) {
					throw bad("Times must be in steps of 15 minutes");
				}
				if (!span.end().isAfter(span.start())) {
					throw bad("A shift must end after it starts");
				}
				if (i > 0 && sorted.get(i - 1).end().isAfter(span.start())) {
					throw bad("Shifts on one day must not overlap");
				}
			}
			if (!sorted.isEmpty()) {
				week.put(day.weekday(), sorted);
			}
		}
		return week;
	}

	private static String name(String displayName) {
		String clean = displayName == null ? "" : displayName.strip();
		if (clean.isEmpty() || clean.length() > MAX_NAME) {
			throw bad("The name must be 1 to " + MAX_NAME + " characters");
		}
		return clean;
	}

	private static String email(String email) {
		String clean = email == null ? "" : email.strip();
		if (clean.length() > MAX_EMAIL || !clean.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")) {
			throw bad("Enter a valid email address");
		}
		return clean;
	}

	private static String password(String password) {
		if (password == null || password.length() < MIN_PASSWORD
				|| password.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > MAX_PASSWORD) {
			throw bad("The password must be " + MIN_PASSWORD + " to " + MAX_PASSWORD + " characters");
		}
		return password;
	}

	private static ResponseStatusException bad(String message) {
		return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
	}

	private static ResponseStatusException noBarber() {
		return new ResponseStatusException(HttpStatus.NOT_FOUND, "No such barber");
	}

}
