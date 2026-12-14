package com.barbershop.availability;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Collection;
import java.util.List;
import java.util.TreeSet;

/** Works out free start times. No database access, so every rule can be tested directly. */
final class SlotCalculator {

	/** How often a slot can start, counted from the beginning of a shift. */
	static final Duration STEP = Duration.ofMinutes(15);

	record Shift(LocalTime start, LocalTime end) {
	}

	/** Time a barber is taken: from {@code start} up to, but not including, {@code end}. */
	record Busy(Instant start, Instant end) {
	}

	/** One barber's shifts on the requested weekday, and everything that blocks them. */
	record BarberDay(List<Shift> shifts, List<Busy> busy) {
	}

	private SlotCalculator() {
	}

	/** Start times when at least one of the barbers is free for the whole duration, in order. */
	static List<OffsetDateTime> freeStarts(LocalDate date, ZoneId zone, Duration duration, Instant now,
			Collection<BarberDay> barbers) {
		var starts = new TreeSet<Instant>();
		for (BarberDay barber : barbers) {
			for (Shift shift : barber.shifts()) {
				Instant shiftEnd = date.atTime(shift.end()).atZone(zone).toInstant();
				for (Instant start = date.atTime(shift.start()).atZone(zone).toInstant();
						!start.plus(duration).isAfter(shiftEnd);
						start = start.plus(STEP)) {
					if (!start.isBefore(now) && isFree(start, start.plus(duration), barber.busy())) {
						starts.add(start);
					}
				}
			}
		}
		return starts.stream().map(start -> start.atZone(zone).toOffsetDateTime()).toList();
	}

	private static boolean isFree(Instant start, Instant end, List<Busy> busy) {
		return busy.stream().noneMatch(b -> start.isBefore(b.end()) && b.start().isBefore(end));
	}

}
