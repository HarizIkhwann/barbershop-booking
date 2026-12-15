package com.barbershop.payment;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Reads and writes payments and received webhook events. It starts no transactions: its callers do. */
@Repository
public class PaymentRepository {

	record Payment(long bookingId, int amountSen, String status) {
	}

	private final JdbcClient jdbc;

	PaymentRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	public void insertPending(long bookingId, String sessionId, int amountSen, String checkoutUrl) {
		jdbc.sql("""
				INSERT INTO payment (booking_id, stripe_session_id, amount_sen, status, checkout_url)
				VALUES (:booking, :session, :amount, 'PENDING', :url)
				""")
				.param("booking", bookingId)
				.param("session", sessionId)
				.param("amount", amountSen)
				.param("url", checkoutUrl)
				.update();
	}

	/** Checkout sessions still open although their booking has expired. */
	public List<String> openSessionsOfExpiredBookings() {
		return jdbc.sql("""
				SELECT p.stripe_session_id FROM payment p JOIN booking b ON b.id = p.booking_id
				WHERE p.status = 'PENDING' AND b.status = 'EXPIRED'
				""").query(String.class).list();
	}

	public void markExpired(String sessionId) {
		jdbc.sql("UPDATE payment SET status = 'EXPIRED' WHERE stripe_session_id = :id AND status = 'PENDING'")
				.param("id", sessionId)
				.update();
	}

	/** Returns false when the event was already recorded. */
	boolean recordEvent(String eventId, String type, String payload) {
		return jdbc.sql("""
				INSERT INTO webhook_event (stripe_event_id, event_type, payload) VALUES (:id, :type, :payload)
				ON CONFLICT (stripe_event_id) DO NOTHING
				""")
				.param("id", eventId)
				.param("type", type)
				.param("payload", payload)
				.update() > 0;
	}

	Optional<Payment> findBySession(String sessionId) {
		return jdbc.sql("SELECT booking_id, amount_sen, status FROM payment WHERE stripe_session_id = :id")
				.param("id", sessionId)
				.query((rs, i) -> new Payment(rs.getLong("booking_id"), rs.getInt("amount_sen"), rs.getString("status")))
				.optional();
	}

	Optional<Long> pendingBookingId(String sessionId) {
		return jdbc.sql("SELECT booking_id FROM payment WHERE stripe_session_id = :id AND status = 'PENDING'")
				.param("id", sessionId)
				.query(Long.class)
				.optional();
	}

	void markSettled(String sessionId, String status, OffsetDateTime paidAt) {
		jdbc.sql("UPDATE payment SET status = :status, paid_at = :now WHERE stripe_session_id = :id")
				.param("status", status)
				.param("now", paidAt)
				.param("id", sessionId)
				.update();
	}

}
