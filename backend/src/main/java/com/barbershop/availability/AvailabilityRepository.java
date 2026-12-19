package com.barbershop.availability;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import com.barbershop.availability.SlotCalculator.Busy;
import com.barbershop.availability.SlotCalculator.Shift;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
class AvailabilityRepository {

	private final JdbcTemplate jdbc;

	AvailabilityRepository(JdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	/** Length in minutes of an active service. */
	/** The length of a service. A booking being moved may use a service that has since been turned off. */
	Optional<Integer> serviceMinutes(long serviceId, boolean mustBeActive) {
		return jdbc.queryForList("SELECT duration_min FROM service WHERE id = ? AND (active OR NOT ?)", Integer.class,
				serviceId, mustBeActive)
				.stream()
				.findFirst();
	}

	List<Long> activeBarberIds() {
		return jdbc.queryForList("SELECT id FROM barber WHERE active ORDER BY id", Long.class);
	}

	/** Shifts for one ISO weekday (1 = Monday), by barber. */
	Map<Long, List<Shift>> shifts(int weekday) {
		record Row(long barberId, Shift shift) {
		}
		return jdbc
				.query("SELECT barber_id, start_time, end_time FROM working_hours WHERE weekday = ?",
						(rs, i) -> new Row(rs.getLong("barber_id"),
								new Shift(rs.getObject("start_time", LocalTime.class),
										rs.getObject("end_time", LocalTime.class))),
						weekday)
				.stream()
				.collect(Collectors.groupingBy(Row::barberId, Collectors.mapping(Row::shift, Collectors.toList())));
	}

	/**
	 * Bookings and time off that overlap the period, by barber. An unpaid hold counts only until it runs out,
	 * whether or not anything has marked it expired yet. A booking being moved does not block itself:
	 * pass its id as {@code ignoreBookingId}, or null.
	 */
	Map<Long, List<Busy>> busy(OffsetDateTime from, OffsetDateTime to, OffsetDateTime now, Long ignoreBookingId) {
		record Row(long barberId, Busy busy) {
		}
		return jdbc.query("""
				SELECT barber_id, starts_at, ends_at FROM booking
				WHERE starts_at < ? AND ends_at > ?
				  AND id <> COALESCE(CAST(? AS bigint), -1)
				  AND (status IN ('CONFIRMED', 'COMPLETED', 'NO_SHOW')
				       OR (status = 'PENDING_PAYMENT' AND (hold_expires_at IS NULL OR hold_expires_at > ?)))
				UNION ALL
				SELECT barber_id, starts_at, ends_at FROM time_off
				WHERE starts_at < ? AND ends_at > ?
				""",
				(rs, i) -> new Row(rs.getLong("barber_id"), new Busy(instant(rs, "starts_at"), instant(rs, "ends_at"))),
				to, from, ignoreBookingId, now, to, from)
				.stream()
				.collect(Collectors.groupingBy(Row::barberId, Collectors.mapping(Row::busy, Collectors.toList())));
	}

	private static Instant instant(ResultSet rs, String column) throws SQLException {
		return rs.getObject(column, OffsetDateTime.class).toInstant();
	}

}
