package com.barbershop.availability;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.barbershop.availability.SlotCalculator.BarberDay;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AvailabilityService {

	/** The last bookable date is this many days after today. */
	private static final int BOOKING_WINDOW_DAYS = 14;

	private final AvailabilityRepository repository;

	private final Clock clock;

	AvailabilityService(AvailabilityRepository repository, Clock clock) {
		this.repository = repository;
		this.clock = clock;
	}

	/** Free start times. A null {@code barberId} means any barber. */
	@Transactional(readOnly = true)
	public List<OffsetDateTime> slots(long serviceId, LocalDate date, Long barberId) {
		return slots(serviceId, date, barberId, null);
	}

	/** As above, for a booking that is being moved: its own time counts as free. */
	@Transactional(readOnly = true)
	public List<OffsetDateTime> slots(long serviceId, LocalDate date, Long barberId, Long ignoreBookingId) {
		Duration duration = duration(serviceId, date, ignoreBookingId == null);
		return freeStarts(date, duration, List.copyOf(days(date, barberId, ignoreBookingId).values()));
	}

	/** The barbers who can take a booking that starts exactly then. */
	@Transactional(readOnly = true)
	public List<Long> freeBarbers(long serviceId, OffsetDateTime startsAt, Long barberId) {
		return freeBarbers(serviceId, startsAt, barberId, null);
	}

	/** As above, for a booking that is being moved: its own time counts as free. */
	@Transactional(readOnly = true)
	public List<Long> freeBarbers(long serviceId, OffsetDateTime startsAt, Long barberId, Long ignoreBookingId) {
		LocalDate date = startsAt.atZoneSameInstant(clock.getZone()).toLocalDate();
		Duration duration = duration(serviceId, date, ignoreBookingId == null);
		return days(date, barberId, ignoreBookingId).entrySet()
				.stream()
				.filter(day -> freeStarts(date, duration, List.of(day.getValue())).stream()
						.anyMatch(start -> start.isEqual(startsAt)))
				.map(Map.Entry::getKey)
				.toList();
	}

	private List<OffsetDateTime> freeStarts(LocalDate date, Duration duration, List<BarberDay> days) {
		return SlotCalculator.freeStarts(date, clock.getZone(), duration, clock.instant(), days);
	}

	private Duration duration(long serviceId, LocalDate date, boolean mustBeActive) {
		LocalDate today = LocalDate.now(clock);
		if (date.isBefore(today) || date.isAfter(today.plusDays(BOOKING_WINDOW_DAYS))) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Date is outside the booking window");
		}
		return repository.serviceMinutes(serviceId, mustBeActive)
				.map(Duration::ofMinutes)
				.orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No such service"));
	}

	private Map<Long, BarberDay> days(LocalDate date, Long barberId, Long ignoreBookingId) {
		List<Long> barbers = repository.activeBarberIds();
		if (barberId != null) {
			if (!barbers.contains(barberId)) {
				throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No such barber");
			}
			barbers = List.of(barberId);
		}
		var zone = clock.getZone();
		var shifts = repository.shifts(date.getDayOfWeek().getValue());
		var busy = repository.busy(date.atStartOfDay(zone).toOffsetDateTime(),
				date.plusDays(1).atStartOfDay(zone).toOffsetDateTime(), OffsetDateTime.now(clock),
				ignoreBookingId);
		var days = new LinkedHashMap<Long, BarberDay>();
		for (Long id : barbers) {
			days.put(id, new BarberDay(shifts.getOrDefault(id, List.of()), busy.getOrDefault(id, List.of())));
		}
		return days;
	}

}
