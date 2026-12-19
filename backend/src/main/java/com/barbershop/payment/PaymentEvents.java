package com.barbershop.payment;

import java.time.Clock;
import java.time.OffsetDateTime;

import com.barbershop.booking.BookingLifecycle;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Applies a verified Stripe event. This is the only place a booking becomes paid. */
@Service
class PaymentEvents {

	private static final Logger log = LoggerFactory.getLogger(PaymentEvents.class);

	private final PaymentRepository payments;

	private final JsonMapper json;

	private final BookingLifecycle bookings;

	private final Clock clock;

	PaymentEvents(PaymentRepository payments, JsonMapper json, BookingLifecycle bookings, Clock clock) {
		this.payments = payments;
		this.json = json;
		this.bookings = bookings;
		this.clock = clock;
	}

	@Transactional
	void handle(String payload) {
		JsonNode event = json.readTree(payload);
		String type = event.path("type").asString("");
		// Stripe can send an event more than once. Recording it first makes repeats do nothing.
		boolean recorded = payments.recordEvent(event.path("id").asString(""), type, payload);
		if (!recorded) {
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
		var found = payments.findBySession(sessionId);
		if (found.isEmpty()) {
			// Not one of ours, such as a test event. Failing would only make Stripe keep sending it.
			log.warn("Paid event for an unknown checkout session");
			return;
		}
		PaymentRepository.Payment payment = found.get();
		if (payment.status().equals("PAID") || payment.status().equals("REFUND_DUE")
				|| payment.status().equals("REFUNDED")) {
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
		payments.markSettled(sessionId, kept ? "PAID" : "REFUND_DUE", OffsetDateTime.now(clock));
	}

	private void expired(String sessionId) {
		payments.pendingBookingId(sessionId).ifPresent(bookingId -> {
			bookings.release(bookingId);
			payments.markExpired(sessionId);
		});
	}

}
