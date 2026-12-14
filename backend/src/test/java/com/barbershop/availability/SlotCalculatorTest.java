package com.barbershop.availability;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;

import com.barbershop.availability.SlotCalculator.BarberDay;
import com.barbershop.availability.SlotCalculator.Busy;
import com.barbershop.availability.SlotCalculator.Shift;

import org.junit.jupiter.api.Test;

class SlotCalculatorTest {

	static final ZoneId ZONE = ZoneId.of("Asia/Kuala_Lumpur");

	static final LocalDate DAY = LocalDate.of(2027, 1, 4);

	static final Instant LONG_BEFORE = Instant.parse("2027-01-01T00:00:00Z");

	@Test
	void slotsStartEveryQuarterHourAndMustFinishWithinTheShift() {
		assertThat(free(30, LONG_BEFORE, barber(shift("10:00", "11:00"))))
				.containsExactly("10:00", "10:15", "10:30");
	}

	@Test
	void slotsMayTouchABusyPeriodButNotOverlapIt() {
		var barber = barber(List.of(shift("10:00", "12:00")), busy("10:30", "11:00"));

		assertThat(free(30, LONG_BEFORE, barber)).containsExactly("10:00", "11:00", "11:15", "11:30");
	}

	@Test
	void timeOffThatStartsBeforeAndEndsAfterTheDayBlocksEverything() {
		var timeOff = new Busy(Instant.parse("2027-01-03T00:00:00Z"), Instant.parse("2027-01-06T00:00:00Z"));
		var barber = barber(List.of(shift("10:00", "12:00")), timeOff);

		assertThat(free(30, LONG_BEFORE, barber)).isEmpty();
	}

	@Test
	void timesAlreadyPastAreLeftOut() {
		Instant now = DAY.atTime(10, 20).atZone(ZONE).toInstant();

		assertThat(free(30, now, barber(shift("10:00", "11:00")))).containsExactly("10:30");
	}

	@Test
	void anyBarberGivesEveryTimeWhenSomeoneIsFree() {
		var first = barber(List.of(shift("10:00", "11:00")), busy("10:00", "10:30"));
		var second = barber(List.of(shift("10:00", "11:00")), busy("10:30", "11:00"));

		assertThat(free(30, LONG_BEFORE, first, second)).containsExactly("10:00", "10:30");
	}

	@Test
	void splitShiftsLeaveTheBreakEmpty() {
		var barber = barber(shift("10:00", "10:30"), shift("14:00", "14:30"));

		assertThat(free(30, LONG_BEFORE, barber)).containsExactly("10:00", "14:00");
	}

	@Test
	void noShiftMeansNoSlots() {
		assertThat(free(30, LONG_BEFORE, barber())).isEmpty();
	}

	private static List<String> free(int minutes, Instant now, BarberDay... barbers) {
		return SlotCalculator.freeStarts(DAY, ZONE, Duration.ofMinutes(minutes), now, Arrays.asList(barbers))
				.stream()
				.map(OffsetDateTime::toLocalTime)
				.map(LocalTime::toString)
				.toList();
	}

	private static BarberDay barber(Shift... shifts) {
		return new BarberDay(List.of(shifts), List.of());
	}

	private static BarberDay barber(List<Shift> shifts, Busy... busy) {
		return new BarberDay(shifts, List.of(busy));
	}

	private static Shift shift(String start, String end) {
		return new Shift(LocalTime.parse(start), LocalTime.parse(end));
	}

	private static Busy busy(String start, String end) {
		return new Busy(DAY.atTime(LocalTime.parse(start)).atZone(ZONE).toInstant(),
				DAY.atTime(LocalTime.parse(end)).atZone(ZONE).toInstant());
	}

}
