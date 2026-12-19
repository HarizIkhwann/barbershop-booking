package com.barbershop.payment;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Payments that were taken but could not be kept, and the record of refunding them. No transactions here. */
@Repository
class RefundRepository {

	record Row(long paymentId, long bookingId, int amountSen, String status, String sessionId,
			OffsetDateTime paidAt, OffsetDateTime refundedAt, String refundedBy, String note, String customerName,
			String phone, String email, String serviceName, String barberName, OffsetDateTime startsAt) {
	}

	private static final String ROWS = """
			SELECT p.id, p.booking_id, p.amount_sen, p.status, p.stripe_session_id, p.paid_at, p.refunded_at,
			       p.refunded_by, p.refund_note, b.customer_name, b.phone, b.email, s.name AS service,
			       br.display_name AS barber, b.starts_at
			FROM payment p JOIN booking b ON b.id = p.booking_id JOIN service s ON s.id = b.service_id
			     JOIN barber br ON br.id = b.barber_id
			""";

	private final JdbcClient jdbc;

	RefundRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	List<Row> list(boolean due, int limit) {
		return jdbc.sql(ROWS + (due ? "WHERE p.status = 'REFUND_DUE' ORDER BY p.paid_at DESC, p.id DESC "
				: "WHERE p.status = 'REFUNDED' ORDER BY p.refunded_at DESC, p.id DESC ") + "LIMIT :limit")
				.param("limit", limit)
				.query(RefundRepository::row)
				.list();
	}

	Optional<Row> find(long paymentId) {
		return jdbc.sql(ROWS + "WHERE p.id = :id").param("id", paymentId).query(RefundRepository::row).optional();
	}

	int countDue() {
		return jdbc.sql("SELECT count(*) FROM payment WHERE status = 'REFUND_DUE'").query(Integer.class).single();
	}

	/** One statement, so two clicks cannot record it twice. False when it was not due. */
	boolean record(long paymentId, String by, String note, OffsetDateTime now) {
		return jdbc.sql("""
				UPDATE payment SET status = 'REFUNDED', refunded_at = :now, refunded_by = :by, refund_note = :note
				WHERE id = :id AND status = 'REFUND_DUE'
				""")
				.param("now", now)
				.param("by", by)
				.param("note", note)
				.param("id", paymentId)
				.update() == 1;
	}

	/** Waits for any other request making the demo's sample. */
	void lockSample() {
		jdbc.sql("SELECT pg_advisory_xact_lock(hashtext('refund-sample'))").query((rs, i) -> true).single();
	}

	/** A late payment, so the demo has something to refund. Nothing is added when there is no barber or service. */
	boolean insertSample(OffsetDateTime startsAt, String tokenHash, String sessionId, OffsetDateTime paidAt) {
		return jdbc.sql("""
				WITH b AS (
				    INSERT INTO booking (barber_id, service_id, customer_name, phone, email, starts_at, ends_at,
				                         status, manage_token_hash, price_sen, deposit_sen)
				    SELECT (SELECT id FROM barber WHERE active ORDER BY id LIMIT 1), s.id, 'Sample Guest',
				           '012-000 0000', 'late@sample.invalid', :from, :from + make_interval(mins => s.duration_min),
				           'EXPIRED', :token, s.price_sen, 1000
				    FROM (SELECT id, duration_min, price_sen FROM service WHERE active ORDER BY id LIMIT 1) s
				    WHERE EXISTS (SELECT 1 FROM barber WHERE active)
				    RETURNING id
				)
				INSERT INTO payment (booking_id, stripe_session_id, amount_sen, status, paid_at)
				SELECT id, :session, 1000, 'REFUND_DUE', :paid FROM b
				""")
				.param("from", startsAt)
				.param("token", tokenHash)
				.param("session", sessionId)
				.param("paid", paidAt)
				.update() == 1;
	}

	private static Row row(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
		return new Row(rs.getLong("id"), rs.getLong("booking_id"), rs.getInt("amount_sen"), rs.getString("status"),
				rs.getString("stripe_session_id"), rs.getObject("paid_at", OffsetDateTime.class),
				rs.getObject("refunded_at", OffsetDateTime.class), rs.getString("refunded_by"),
				rs.getString("refund_note"), rs.getString("customer_name"), rs.getString("phone"),
				rs.getString("email"), rs.getString("service"), rs.getString("barber"),
				rs.getObject("starts_at", OffsetDateTime.class));
	}

}
