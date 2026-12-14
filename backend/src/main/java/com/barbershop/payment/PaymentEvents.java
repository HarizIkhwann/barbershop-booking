package com.barbershop.payment;

import java.time.Clock;
import java.time.OffsetDateTime;

import com.barbershop.booking.BookingLifecycle;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Applies a verified Stripe event. This is the only place a booking becomes paid. */
@Service
class PaymentEvents {

	private record Payment(long bookingId, int amountSen, String status) {
	}

	private static final Logger log = LoggerFactory.getLogger(PaymentEvents.class);

	private final JdbcClient jdbc;

	private final JsonMapper json;

	private final BookingLifecycle bookings;

	private final Clock clock;

	PaymentEvents(JdbcClient jdbc, JsonMapper json, BookingLifecycle bookings, Clock clock) {
		this.jdbc = jdbc;
		this.json = json;
		this.bookings = bookings;
		this.clock = clock;
	}

	@Transactional
	void handle(String payload) {
		JsonNode event = json.readTree(payload);
		String type = event.path("type").asString("");
		// Stripe can send an event more than once. Recording it first makes repeats do nothing.
		int recorded = jdbc.sql("""
				INSERT INTO webhook_event (stripe_event_id, event_type, payload) VALUES (:id, :type, :payload)
				ON CONFLICT (stripe_event_id) DO NOTHING
				""")
				.param("id", event.path("id").asString(""))
				.param("type", type)
				.param("payload", payload)
				.update();
		if (recorded == 0) {
			return;
		}

		JsonNode session = event.path("data").path("object");
		String sessionId = session.path("id").asString("");
		if (type.equals("checkout.session.completed") && session.path("payment_status").asString("").equals("paid")) {
			paid(sessionId, session);
		}
		else if (type.equals("checkout.session.expired")) {
			expired(sessionId);
		}
	}

	private void paid(String sessionId, JsonNode session) {
		var found = jdbc.sql("SELECT booking_id, amount_sen, status FROM payment WHERE stripe_session_id = :id")
				.param("id", sessionId)
				.query((rs, i) -> new Payment(rs.getLong("booking_id"), rs.getInt("amount_sen"), rs.getString("status")))
				.optional();
		if (found.isEmpty()) {
			// Not one of ours, such as a test event. Failing would only make Stripe keep sending it.
			log.warn("Paid event for an unknown checkout session");
			return;
		}
		Payment payment = found.get();
		if (payment.status().equals("PAID") || payment.status().equals("REFUND_DUE")) {
			return;
		}
		if (session.path("amount_total").asInt(-1) != payment.amountSen()
				|| !session.path("currency").asString("").equals("myr")
				|| !session.path("client_reference_id").asString("").equals(Long.toString(payment.bookingId()))) {
			log.error("Paid event does not match booking {}", payment.bookingId());
			// Failing undoes the event record and shows up as a failed delivery in Stripe.
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Payment does not match");
		}
		boolean kept = bookings.confirm(payment.bookingId());
		jdbc.sql("UPDATE payment SET status = :status, paid_at = :now WHERE stripe_session_id = :id")
				.param("status", kept ? "PAID" : "REFUND_DUE")
				.param("now", OffsetDateTime.now(clock))
				.param("id", sessionId)
				.update();
	}

	private void expired(String sessionId) {
		jdbc.sql("SELECT booking_id FROM payment WHERE stripe_session_id = :id AND status = 'PENDING'")
				.param("id", sessionId)
				.query(Long.class)
				.optional()
				.ifPresent(bookingId -> {
					bookings.release(bookingId);
					jdbc.sql("UPDATE payment SET status = 'EXPIRED' WHERE stripe_session_id = :id AND status = 'PENDING'")
							.param("id", sessionId)
							.update();
				});
	}

}
