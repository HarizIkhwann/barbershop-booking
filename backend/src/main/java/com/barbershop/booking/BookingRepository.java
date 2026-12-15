package com.barbershop.booking;

import java.time.OffsetDateTime;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Reads and writes bookings. It starts no transactions and holds no rules: its callers do. */
@Repository
class BookingRepository {

	record Offer(String name, int durationMin, int priceSen) {
	}

	record Held(String status, long barberId, OffsetDateTime startsAt, OffsetDateTime endsAt) {
	}

	/** No name, phone or email: whoever holds the link sees only the appointment. */
	record Summary(String status, String serviceName, String barberName, OffsetDateTime startsAt) {
	}

	private final JdbcClient jdbc;

	BookingRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	Offer offer(long serviceId) {
		return jdbc.sql("SELECT name, duration_min, price_sen FROM service WHERE id = :id")
				.param("id", serviceId)
				.query((rs, i) -> new Offer(rs.getString("name"), rs.getInt("duration_min"), rs.getInt("price_sen")))
				.single();
	}

	int countUnpaidHolds(OffsetDateTime now, String email, String phone) {
		return jdbc.sql("""
				SELECT count(*) FROM booking
				WHERE status = 'PENDING_PAYMENT' AND hold_expires_at > :now
				  AND (lower(email) = lower(:email) OR regexp_replace(phone, '[ -]', '', 'g') = :phone)
				""")
				.param("now", now)
				.param("email", email)
				.param("phone", phone)
				.query(Integer.class)
				.single();
	}

	long insertHold(long barberId, long serviceId, String name, String phone, String email, OffsetDateTime from,
			OffsetDateTime to, OffsetDateTime holdUntil, String tokenHash, int priceSen, int depositSen) {
		return jdbc.sql("""
				INSERT INTO booking (barber_id, service_id, customer_name, phone, email, starts_at, ends_at,
				                     status, hold_expires_at, manage_token_hash, price_sen, deposit_sen)
				VALUES (:barber, :service, :name, :phone, :email, :from, :to,
				        'PENDING_PAYMENT', :holdUntil, :token, :price, :deposit)
				RETURNING id
				""")
				.param("barber", barberId)
				.param("service", serviceId)
				.param("name", name)
				.param("phone", phone)
				.param("email", email)
				.param("from", from)
				.param("to", to)
				.param("holdUntil", holdUntil)
				.param("token", tokenHash)
				.param("price", priceSen)
				.param("deposit", depositSen)
				.query(Long.class)
				.single();
	}

	/** Locks the row until the surrounding transaction ends. */
	Held lock(long bookingId) {
		return jdbc.sql("SELECT status, barber_id, starts_at, ends_at FROM booking WHERE id = :id FOR UPDATE")
				.param("id", bookingId)
				.query((rs, i) -> new Held(rs.getString("status"), rs.getLong("barber_id"),
						rs.getObject("starts_at", OffsetDateTime.class),
						rs.getObject("ends_at", OffsetDateTime.class)))
				.single();
	}

	/** True when another booking or time off overlaps the period. */
	boolean overlaps(long bookingId, long barberId, OffsetDateTime from, OffsetDateTime to) {
		return jdbc.sql("""
				SELECT EXISTS (
				    SELECT 1 FROM booking
				    WHERE barber_id = :barber AND id <> :id AND starts_at < :to AND ends_at > :from
				      AND status <> 'EXPIRED'
				    UNION ALL
				    SELECT 1 FROM time_off WHERE barber_id = :barber AND starts_at < :to AND ends_at > :from
				)
				""")
				.param("barber", barberId)
				.param("id", bookingId)
				.param("from", from)
				.param("to", to)
				.query(Boolean.class)
				.single();
	}

	void confirm(long bookingId, String manageTokenHash) {
		jdbc.sql("""
				UPDATE booking SET status = 'CONFIRMED', hold_expires_at = NULL, manage_token_hash = :hash
				WHERE id = :id
				""")
				.param("hash", manageTokenHash)
				.param("id", bookingId)
				.update();
	}

	BookingConfirmed confirmation(long bookingId, String manageUrl) {
		return jdbc.sql("""
				SELECT b.email, b.customer_name, s.name AS service, br.display_name AS barber, b.starts_at
				FROM booking b JOIN service s ON s.id = b.service_id JOIN barber br ON br.id = b.barber_id
				WHERE b.id = :id
				""")
				.param("id", bookingId)
				.query((rs, i) -> new BookingConfirmed(rs.getString("email"), rs.getString("customer_name"),
						rs.getString("service"), rs.getString("barber"),
						rs.getObject("starts_at", OffsetDateTime.class), manageUrl))
				.single();
	}

	void expireIfPending(long bookingId) {
		jdbc.sql("UPDATE booking SET status = 'EXPIRED' WHERE id = :id AND status = 'PENDING_PAYMENT'")
				.param("id", bookingId)
				.update();
	}

	/**
	 * The database's no-overlap rule cannot read the clock, so holds that ran out must be marked before
	 * anything else can use their time.
	 */
	void expireStaleHolds(long barberId, OffsetDateTime now, OffsetDateTime from, OffsetDateTime to) {
		jdbc.sql("""
				UPDATE booking SET status = 'EXPIRED'
				WHERE barber_id = :barber AND status = 'PENDING_PAYMENT' AND hold_expires_at <= :now
				  AND starts_at < :to AND ends_at > :from
				""")
				.param("barber", barberId)
				.param("now", now)
				.param("from", from)
				.param("to", to)
				.update();
	}

	void expireAllStaleHolds(OffsetDateTime now) {
		jdbc.sql("UPDATE booking SET status = 'EXPIRED' WHERE status = 'PENDING_PAYMENT' AND hold_expires_at <= :now")
				.param("now", now)
				.update();
	}

	Optional<Summary> summaryByPaymentSession(String sessionId) {
		return summary("b.id = (SELECT booking_id FROM payment WHERE stripe_session_id = :key)", sessionId);
	}

	Optional<Summary> summaryByManageToken(String tokenHash) {
		return summary("b.manage_token_hash = :key", tokenHash);
	}

	private Optional<Summary> summary(String condition, String key) {
		return jdbc.sql("""
				SELECT b.status, s.name AS service, br.display_name AS barber, b.starts_at
				FROM booking b JOIN service s ON s.id = b.service_id JOIN barber br ON br.id = b.barber_id
				WHERE %s
				""".formatted(condition))
				.param("key", key)
				.query((rs, i) -> new Summary(rs.getString("status"), rs.getString("service"), rs.getString("barber"),
						rs.getObject("starts_at", OffsetDateTime.class)))
				.optional();
	}

}
