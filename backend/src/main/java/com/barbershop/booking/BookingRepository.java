package com.barbershop.booking;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.List;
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

	/** A live booking made under a request key: the details a repeat must match, and its payment page. */
	record Keyed(long id, String status, long serviceId, long barberId, OffsetDateTime startsAt, String name,
			String phone, String email, String sessionId, String checkoutUrl) {
	}

	/** What a move needs to know about a booking found by its secret link. */
	record Movable(long id, String status, long serviceId, long barberId, OffsetDateTime startsAt,
			OffsetDateTime endsAt, OffsetDateTime rescheduledAt) {
	}

	/** A booking as its barber sees it. */
	record Visit(long id, String status, OffsetDateTime startsAt, OffsetDateTime endsAt, String serviceName,
			String customerName, String phone, String email) {
	}

	record Service(long id, int durationMin, int priceSen) {
	}

	record Shift(LocalTime start, LocalTime end) {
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
			OffsetDateTime to, OffsetDateTime holdUntil, String tokenHash, int priceSen, int depositSen,
			String requestKey) {
		return jdbc.sql("""
				INSERT INTO booking (barber_id, service_id, customer_name, phone, email, starts_at, ends_at,
				                     status, hold_expires_at, manage_token_hash, price_sen, deposit_sen, request_key)
				VALUES (:barber, :service, :name, :phone, :email, :from, :to,
				        'PENDING_PAYMENT', :holdUntil, :token, :price, :deposit, :key)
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
				.param("key", requestKey)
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

	/**
	 * Takes a shared lock on the barber's row until the surrounding transaction ends. Making a hold or a move takes
	 * it, and adding time off takes the exclusive lock, so the two cannot miss each other.
	 */
	void lockBarberShared(long barberId) {
		jdbc.sql("SELECT id FROM barber WHERE id = :id FOR SHARE").param("id", barberId).query(Long.class).optional();
	}

	/** Whether the barber is on, so can still take bookings. Call it holding the barber lock. */
	boolean barberActive(long barberId) {
		return jdbc.sql("SELECT COALESCE((SELECT active FROM barber WHERE id = :id), false)")
				.param("id", barberId)
				.query(Boolean.class)
				.single();
	}

	boolean inTimeOff(long barberId, OffsetDateTime from, OffsetDateTime to) {
		return jdbc.sql("SELECT EXISTS (SELECT 1 FROM time_off WHERE barber_id = :barber AND starts_at < :to AND ends_at > :from)")
				.param("barber", barberId)
				.param("from", from)
				.param("to", to)
				.query(Boolean.class)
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

	/** Ends the hold made under a key once it ran out, so the key can be used for a new booking. */
	void expireStaleHoldWithKey(String requestKey, OffsetDateTime now) {
		jdbc.sql("""
				UPDATE booking SET status = 'EXPIRED'
				WHERE request_key = :key AND status = 'PENDING_PAYMENT' AND hold_expires_at <= :now
				""")
				.param("key", requestKey)
				.param("now", now)
				.update();
	}

	Optional<Keyed> findLiveByKey(String requestKey) {
		return jdbc.sql("""
				SELECT b.id, b.status, b.service_id, b.barber_id, b.starts_at, b.customer_name, b.phone, b.email,
				       p.stripe_session_id, p.checkout_url
				FROM booking b LEFT JOIN payment p ON p.booking_id = b.id
				WHERE b.request_key = :key AND b.status <> 'EXPIRED'
				""")
				.param("key", requestKey)
				.query((rs, i) -> new Keyed(rs.getLong("id"), rs.getString("status"), rs.getLong("service_id"),
						rs.getLong("barber_id"), rs.getObject("starts_at", OffsetDateTime.class),
						rs.getString("customer_name"), rs.getString("phone"), rs.getString("email"),
						rs.getString("stripe_session_id"), rs.getString("checkout_url")))
				.optional();
	}

	Optional<Movable> findByManageToken(String tokenHash) {
		return movable("", tokenHash);
	}

	/** Locks the row until the surrounding transaction ends. */
	Optional<Movable> lockByManageToken(String tokenHash) {
		return movable(" FOR UPDATE", tokenHash);
	}

	private Optional<Movable> movable(String lock, String tokenHash) {
		return jdbc.sql("""
				SELECT id, status, service_id, barber_id, starts_at, ends_at, rescheduled_at
				FROM booking WHERE manage_token_hash = :hash""" + lock)
				.param("hash", tokenHash)
				.query(BookingRepository::movable)
				.optional();
	}

	private static Movable movable(ResultSet rs, int i) throws SQLException {
		return new Movable(rs.getLong("id"), rs.getString("status"), rs.getLong("service_id"), rs.getLong("barber_id"),
				rs.getObject("starts_at", OffsetDateTime.class), rs.getObject("ends_at", OffsetDateTime.class),
				rs.getObject("rescheduled_at", OffsetDateTime.class));
	}

	/** Writes the new place. {@code movedAt} is null when the move is not the customer's own, so it is left as it was. */
	void move(long bookingId, long barberId, OffsetDateTime from, OffsetDateTime to, OffsetDateTime movedAt) {
		jdbc.sql("""
				UPDATE booking SET barber_id = :barber, starts_at = :from, ends_at = :to,
				                   rescheduled_at = COALESCE(CAST(:at AS timestamptz), rescheduled_at)
				WHERE id = :id
				""")
				.param("barber", barberId)
				.param("from", from)
				.param("to", to)
				.param("at", movedAt, java.sql.Types.TIMESTAMP_WITH_TIMEZONE)
				.param("id", bookingId)
				.update();
	}

	Optional<Movable> findById(long bookingId) {
		return movableById("", bookingId);
	}

	/** Locks the row until the surrounding transaction ends. */
	Optional<Movable> lockById(long bookingId) {
		return movableById(" FOR UPDATE", bookingId);
	}

	private Optional<Movable> movableById(String lock, long bookingId) {
		return jdbc.sql("""
				SELECT id, status, service_id, barber_id, starts_at, ends_at, rescheduled_at
				FROM booking WHERE id = :id""" + lock)
				.param("id", bookingId)
				.query(BookingRepository::movable)
				.optional();
	}

	/** A booking as the owner sees it. */
	record Row(long id, String status, OffsetDateTime startsAt, OffsetDateTime endsAt, String serviceName,
			long barberId, String barberName, String customerName, String phone, String email, int priceSen,
			int depositSen) {
	}

	/** Bookings starting in the period, earliest first, one more than {@code limit} so the caller can tell. */
	List<Row> rows(OffsetDateTime from, OffsetDateTime to, Long barberId, List<String> statuses, int limit) {
		return jdbc.sql(ROWS + """
				WHERE b.starts_at >= :from AND b.starts_at < :to AND b.status IN (:statuses)
				  AND (CAST(:barber AS bigint) IS NULL OR b.barber_id = :barber)
				ORDER BY b.starts_at, b.id
				LIMIT :limit
				""")
				.param("from", from)
				.param("to", to)
				.param("statuses", statuses)
				.param("barber", barberId, java.sql.Types.BIGINT)
				.param("limit", limit + 1)
				.query(BookingRepository::row)
				.list();
	}

	Optional<Row> row(long bookingId) {
		return jdbc.sql(ROWS + "WHERE b.id = :id").param("id", bookingId).query(BookingRepository::row).optional();
	}

	private static final String ROWS = """
			SELECT b.id, b.status, b.starts_at, b.ends_at, s.name AS service, br.id AS barber_id,
			       br.display_name AS barber, b.customer_name, b.phone, b.email, b.price_sen, b.deposit_sen
			FROM booking b JOIN service s ON s.id = b.service_id JOIN barber br ON br.id = b.barber_id
			""";

	private static Row row(ResultSet rs, int i) throws SQLException {
		return new Row(rs.getLong("id"), rs.getString("status"), rs.getObject("starts_at", OffsetDateTime.class),
				rs.getObject("ends_at", OffsetDateTime.class), rs.getString("service"), rs.getLong("barber_id"),
				rs.getString("barber"), rs.getString("customer_name"), rs.getString("phone"), rs.getString("email"),
				rs.getInt("price_sen"), rs.getInt("deposit_sen"));
	}

	void expireAllStaleHolds(OffsetDateTime now) {
		jdbc.sql("UPDATE booking SET status = 'EXPIRED' WHERE status = 'PENDING_PAYMENT' AND hold_expires_at <= :now")
				.param("now", now)
				.update();
	}

	/** Confirmed and closed bookings starting in the period, earliest first. */
	List<Visit> visits(long barberId, OffsetDateTime from, OffsetDateTime to) {
		return visits("b.barber_id = :barber AND b.starts_at >= :from AND b.starts_at < :to")
				.param("barber", barberId)
				.param("from", from)
				.param("to", to)
				.query(BookingRepository::visit)
				.list();
	}

	Optional<Visit> visit(long bookingId, long barberId) {
		return jdbc.sql("""
				SELECT b.id, b.status, b.starts_at, b.ends_at, s.name AS service, b.customer_name, b.phone, b.email
				FROM booking b JOIN service s ON s.id = b.service_id
				WHERE b.id = :id AND b.barber_id = :barber
				""")
				.param("id", bookingId)
				.param("barber", barberId)
				.query(BookingRepository::visit)
				.optional();
	}

	private JdbcClient.StatementSpec visits(String condition) {
		return jdbc.sql("""
				SELECT b.id, b.status, b.starts_at, b.ends_at, s.name AS service, b.customer_name, b.phone, b.email
				FROM booking b JOIN service s ON s.id = b.service_id
				WHERE b.status IN ('CONFIRMED', 'COMPLETED', 'NO_SHOW') AND %s
				ORDER BY b.starts_at
				""".formatted(condition));
	}

	private static Visit visit(ResultSet rs, int row) throws SQLException {
		return new Visit(rs.getLong("id"), rs.getString("status"), rs.getObject("starts_at", OffsetDateTime.class),
				rs.getObject("ends_at", OffsetDateTime.class), rs.getString("service"), rs.getString("customer_name"),
				rs.getString("phone"), rs.getString("email"));
	}

	/**
	 * Closes a started booking of this barber. A closed one can still be swapped if it started on or after
	 * {@code swappableFrom}. One statement, so two taps cannot get in each other's way.
	 */
	boolean close(long bookingId, long barberId, String status, OffsetDateTime now, OffsetDateTime swappableFrom) {
		return jdbc.sql("""
				UPDATE booking SET status = :status
				WHERE id = :id AND barber_id = :barber AND starts_at <= :now
				  AND (status = 'CONFIRMED' OR (status IN ('COMPLETED', 'NO_SHOW') AND starts_at >= :swappableFrom))
				""")
				.param("status", status)
				.param("id", bookingId)
				.param("barber", barberId)
				.param("now", now)
				.param("swappableFrom", swappableFrom)
				.update() == 1;
	}

	/** Waits for any other transaction making sample bookings for this barber. */
	void lockSamples(long barberId) {
		jdbc.sql("SELECT pg_advisory_xact_lock(:barber)").param("barber", barberId).query((rs, i) -> true).single();
	}

	boolean hasSamples(long barberId, String emailDomain, OffsetDateTime from, OffsetDateTime to) {
		return jdbc.sql("""
				SELECT EXISTS (SELECT 1 FROM booking WHERE barber_id = :barber AND email LIKE :email
				               AND starts_at >= :from AND starts_at < :to)
				""")
				.param("barber", barberId)
				.param("email", "%@" + emailDomain)
				.param("from", from)
				.param("to", to)
				.query(Boolean.class)
				.single();
	}

	List<Shift> shifts(long barberId, int weekday) {
		return jdbc.sql("""
				SELECT start_time, end_time FROM working_hours
				WHERE barber_id = :barber AND weekday = :weekday ORDER BY start_time
				""")
				.param("barber", barberId)
				.param("weekday", weekday)
				.query((rs, i) -> new Shift(rs.getObject("start_time", LocalTime.class),
						rs.getObject("end_time", LocalTime.class)))
				.list();
	}

	List<Service> activeServices() {
		return jdbc.sql("SELECT id, duration_min, price_sen FROM service WHERE active ORDER BY id")
				.query((rs, i) -> new Service(rs.getLong("id"), rs.getInt("duration_min"), rs.getInt("price_sen")))
				.list();
	}

	/** Adds a confirmed booking with no payment, unless the time is taken. */
	boolean insertSample(long barberId, Service service, String name, String phone, String email, OffsetDateTime from,
			OffsetDateTime to, String tokenHash, int depositSen) {
		return jdbc.sql("""
				INSERT INTO booking (barber_id, service_id, customer_name, phone, email, starts_at, ends_at, status,
				                     manage_token_hash, price_sen, deposit_sen)
				SELECT :barber, :service, :name, :phone, :email, :from, :to, 'CONFIRMED', :token, :price, :deposit
				WHERE NOT EXISTS (SELECT 1 FROM time_off
				                  WHERE barber_id = :barber AND starts_at < :to AND ends_at > :from)
				ON CONFLICT DO NOTHING
				""")
				.param("barber", barberId)
				.param("service", service.id())
				.param("name", name)
				.param("phone", phone)
				.param("email", email)
				.param("from", from)
				.param("to", to)
				.param("token", tokenHash)
				.param("price", service.priceSen())
				.param("deposit", depositSen)
				.update() == 1;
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
