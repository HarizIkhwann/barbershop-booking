package com.barbershop.booking;

import java.time.Clock;
import java.time.OffsetDateTime;

import com.barbershop.payment.PaymentGateway;
import com.barbershop.payment.PaymentRepository;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Ends holds that ran out and closes their payment pages. It does not run while a free host is asleep, so
 * nothing may depend on it: availability, booking and the webhook all check the clock themselves.
 */
@Component
class ExpiryJob {

	private static final Logger log = LoggerFactory.getLogger(ExpiryJob.class);

	private final BookingRepository bookings;

	private final PaymentRepository payments;

	private final PaymentGateway gateway;

	private final Clock clock;

	ExpiryJob(BookingRepository bookings, PaymentRepository payments, PaymentGateway gateway, Clock clock) {
		this.bookings = bookings;
		this.payments = payments;
		this.gateway = gateway;
		this.clock = clock;
	}

	@Scheduled(initialDelayString = "PT1M", fixedDelayString = "PT1M")
	void run() {
		bookings.expireAllStaleHolds(OffsetDateTime.now(clock));
		var open = payments.openSessionsOfExpiredBookings();
		for (String sessionId : open) {
			try {
				gateway.expire(sessionId);
				payments.markExpired(sessionId);
			}
			catch (RuntimeException ex) {
				// Usually the customer is paying right now. The webhook settles it.
				log.warn("Could not close a payment page: {}", ex.getMessage());
			}
		}
	}

}
