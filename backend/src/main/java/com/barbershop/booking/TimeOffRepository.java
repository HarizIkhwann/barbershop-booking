package com.barbershop.booking;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Reads and writes time off. It starts no transactions and holds no rules: its callers do. */
@Repository
class TimeOffRepository {

	record Entry(long id, long barberId, String barberName, OffsetDateTime startsAt, OffsetDateTime endsAt,
			String reason) {
	}

	/** A booking in the way of time off. */
	record Clash(long id, String status, OffsetDateTime startsAt, OffsetDateTime endsAt, String serviceName,
			String customerName, String phone) {
	}

	private final JdbcClient jdbc;

	TimeOffRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** Locks the barber's row until the surrounding transaction ends. False when there is no such barber. */
	boolean lockBarber(long barberId) {
		return jdbc.sql("SELECT id FROM barber WHERE id = :id FOR UPDATE")
				.param("id", barberId)
				.query(Long.class)
				.optional()
				.isPresent();
	}

	List<Entry> upcoming(OffsetDateTime now, Long barberId) {
		return jdbc.sql("""
				SELECT t.id, t.barber_id, b.display_name, t.starts_at, t.ends_at, t.reason
				FROM time_off t JOIN barber b ON b.id = t.barber_id
				WHERE t.ends_at > :now AND (CAST(:barber AS bigint) IS NULL OR t.barber_id = :barber)
				ORDER BY t.starts_at, t.id
				""")
				.param("now", now)
				.param("barber", barberId, java.sql.Types.BIGINT)
				.query((rs, i) -> new Entry(rs.getLong("id"), rs.getLong("barber_id"), rs.getString("display_name"),
						rs.getObject("starts_at", OffsetDateTime.class), rs.getObject("ends_at", OffsetDateTime.class),
						rs.getString("reason")))
				.list();
	}

	Optional<Entry> find(long id) {
		return jdbc.sql("""
				SELECT t.id, t.barber_id, b.display_name, t.starts_at, t.ends_at, t.reason
				FROM time_off t JOIN barber b ON b.id = t.barber_id WHERE t.id = :id
				""")
				.param("id", id)
				.query((rs, i) -> new Entry(rs.getLong("id"), rs.getLong("barber_id"), rs.getString("display_name"),
						rs.getObject("starts_at", OffsetDateTime.class), rs.getObject("ends_at", OffsetDateTime.class),
						rs.getString("reason")))
				.optional();
	}

	int countUpcoming(OffsetDateTime now) {
		return jdbc.sql("SELECT count(*) FROM time_off WHERE ends_at > :now")
				.param("now", now)
				.query(Integer.class)
				.single();
	}

	boolean overlapsTimeOff(long barberId, OffsetDateTime from, OffsetDateTime to) {
		return jdbc.sql("""
				SELECT EXISTS (SELECT 1 FROM time_off WHERE barber_id = :barber AND starts_at < :to AND ends_at > :from)
				""")
				.param("barber", barberId)
				.param("from", from)
				.param("to", to)
				.query(Boolean.class)
				.single();
	}

	/** Confirmed bookings, and unpaid holds that have not run out, inside the period. Closed ones do not count. */
	List<Clash> clashes(long barberId, OffsetDateTime from, OffsetDateTime to, OffsetDateTime now) {
		return jdbc.sql("""
				SELECT b.id, b.status, b.starts_at, b.ends_at, s.name AS service, b.customer_name, b.phone
				FROM booking b JOIN service s ON s.id = b.service_id
				WHERE b.barber_id = :barber AND b.starts_at < :to AND b.ends_at > :from
				  AND (b.status = 'CONFIRMED' OR (b.status = 'PENDING_PAYMENT' AND b.hold_expires_at > :now))
				ORDER BY b.starts_at, b.id
				""")
				.param("barber", barberId)
				.param("from", from)
				.param("to", to)
				.param("now", now)
				.query((rs, i) -> new Clash(rs.getLong("id"), rs.getString("status"),
						rs.getObject("starts_at", OffsetDateTime.class), rs.getObject("ends_at", OffsetDateTime.class),
						rs.getString("service"), rs.getString("customer_name"), rs.getString("phone")))
				.list();
	}

	long insert(long barberId, OffsetDateTime from, OffsetDateTime to, String reason) {
		return jdbc.sql("""
				INSERT INTO time_off (barber_id, starts_at, ends_at, reason) VALUES (:barber, :from, :to, :reason)
				RETURNING id
				""")
				.param("barber", barberId)
				.param("from", from)
				.param("to", to)
				.param("reason", reason)
				.query(Long.class)
				.single();
	}

	/** Removes time off that has not ended. False when there is none. */
	boolean delete(long id, OffsetDateTime now) {
		return jdbc.sql("DELETE FROM time_off WHERE id = :id AND ends_at > :now")
				.param("id", id)
				.param("now", now)
				.update() == 1;
	}

}
