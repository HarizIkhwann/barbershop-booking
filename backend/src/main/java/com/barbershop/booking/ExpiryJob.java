package com.barbershop.booking;

import java.time.Clock;
import java.time.OffsetDateTime;

import com.barbershop.payment.PaymentGateway;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Ends holds that ran out and closes their payment pages. It does not run while a free host is asleep, so
 * nothing may depend on it: availability, booking and the webhook all check the clock themselves.
 */
@Component
class ExpiryJob {

	private static final Logger log = LoggerFactory.getLogger(ExpiryJob.class);

	private final JdbcClient jdbc;

	private final PaymentGateway payments;

	private final Clock clock;

	ExpiryJob(JdbcClient jdbc, PaymentGateway payments, Clock clock) {
		this.jdbc = jdbc;
		this.payments = payments;
		this.clock = clock;
	}

	@Scheduled(initialDelayString = "PT1M", fixedDelayString = "PT1M")
	void run() {
		jdbc.sql("UPDATE booking SET status = 'EXPIRED' WHERE status = 'PENDING_PAYMENT' AND hold_expires_at <= :now")
				.param("now", OffsetDateTime.now(clock))
				.update();
		var open = jdbc.sql("""
				SELECT p.stripe_session_id FROM payment p JOIN booking b ON b.id = p.booking_id
				WHERE p.status = 'PENDING' AND b.status = 'EXPIRED'
				""").query(String.class).list();
		for (String sessionId : open) {
			try {
				payments.expire(sessionId);
				jdbc.sql("UPDATE payment SET status = 'EXPIRED' WHERE stripe_session_id = :id AND status = 'PENDING'")
						.param("id", sessionId)
						.update();
			}
			catch (RuntimeException ex) {
				// Usually the customer is paying right now. The webhook settles it.
				log.warn("Could not close a payment page: {}", ex.getMessage());
			}
		}
	}

}
