package com.barbershop.booking;

import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Optional;

import com.barbershop.availability.AvailabilityService;
import com.barbershop.payment.PaymentGateway;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/** Holds a slot and starts payment. Deliberately not one transaction: none stays open while Stripe is called. */
@Service
class BookingService {

	static final Duration HOLD = Duration.ofMinutes(10);

	static final int DEPOSIT_SEN = 1000;

	/** How many holds one email or phone number can have waiting for payment. */
	private static final int UNPAID_HOLDS = 2;

	static class TooManyUnpaidHolds extends RuntimeException {
	}

	record NewBooking(long serviceId, Long barberId, OffsetDateTime startsAt, String name, String phone,
			String email) {
	}

	private record Offer(String name, int durationMin, int priceSen) {
	}

	private static final Logger log = LoggerFactory.getLogger(BookingService.class);

	private final JdbcClient jdbc;

	private final TransactionTemplate transaction;

	private final AvailabilityService availability;

	private final BookingLifecycle lifecycle;

	private final PaymentGateway payments;

	private final Clock clock;

	BookingService(JdbcClient jdbc, TransactionTemplate transaction, AvailabilityService availability,
			BookingLifecycle lifecycle, PaymentGateway payments, Clock clock) {
		this.jdbc = jdbc;
		this.transaction = transaction;
		this.availability = availability;
		this.lifecycle = lifecycle;
		this.payments = payments;
		this.clock = clock;
	}

	/** Returns the address of the payment page. */
	String book(NewBooking request) {
		if (!payments.isConfigured()) {
			throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Online payment is not set up");
		}
		refuseTooManyUnpaidHolds(request);
		var barbers = availability.freeBarbers(request.serviceId(), request.startsAt(), request.barberId());
		Offer offer = jdbc.sql("SELECT name, duration_min, price_sen FROM service WHERE id = :id")
				.param("id", request.serviceId())
				.query((rs, i) -> new Offer(rs.getString("name"), rs.getInt("duration_min"), rs.getInt("price_sen")))
				.single();

		// With "anyone free", someone else may take the first barber between the check and the insert.
		long bookingId = barbers.stream()
				.map(barber -> hold(barber, offer, request))
				.flatMap(Optional::stream)
				.findFirst()
				.orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "That time is taken"));

		try {
			var page = payments.createCheckout(new PaymentGateway.Checkout(bookingId, request.email().strip(),
					DEPOSIT_SEN, "Deposit for " + offer.name()));
			jdbc.sql("""
					INSERT INTO payment (booking_id, stripe_session_id, amount_sen, status)
					VALUES (:booking, :session, :amount, 'PENDING')
					""")
					.param("booking", bookingId)
					.param("session", page.sessionId())
					.param("amount", DEPOSIT_SEN)
					.update();
			return page.url();
		}
		catch (RuntimeException ex) {
			log.error("Could not start payment for booking {}", bookingId, ex);
			lifecycle.release(bookingId);
			throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Payment could not start");
		}
	}

	/** A second layer under the limit per address. Two requests at the same instant can slip one extra through. */
	private void refuseTooManyUnpaidHolds(NewBooking request) {
		int waiting = jdbc.sql("""
				SELECT count(*) FROM booking
				WHERE status = 'PENDING_PAYMENT' AND hold_expires_at > :now
				  AND (lower(email) = lower(:email) OR regexp_replace(phone, '[ -]', '', 'g') = :phone)
				""")
				.param("now", OffsetDateTime.now(clock))
				.param("email", request.email().strip())
				.param("phone", request.phone().replaceAll("[ -]", ""))
				.query(Integer.class)
				.single();
		if (waiting >= UNPAID_HOLDS) {
			throw new TooManyUnpaidHolds();
		}
	}

	private Optional<Long> hold(long barberId, Offer offer, NewBooking request) {
		OffsetDateTime from = request.startsAt();
		OffsetDateTime to = from.plusMinutes(offer.durationMin());
		try {
			return Optional.of(transaction.execute(status -> {
				lifecycle.expireStaleHolds(barberId, from, to);
				return jdbc.sql("""
						INSERT INTO booking (barber_id, service_id, customer_name, phone, email, starts_at, ends_at,
						                     status, hold_expires_at, manage_token_hash, price_sen, deposit_sen)
						VALUES (:barber, :service, :name, :phone, :email, :from, :to,
						        'PENDING_PAYMENT', :holdUntil, :token, :price, :deposit)
						RETURNING id
						""")
						.param("barber", barberId)
						.param("service", request.serviceId())
						.param("name", request.name().strip())
						.param("phone", request.phone().strip())
						.param("email", request.email().strip())
						.param("from", from)
						.param("to", to)
						.param("holdUntil", OffsetDateTime.now(clock).plus(HOLD))
						.param("token", ManageTokens.hash(ManageTokens.create()))
						.param("price", offer.priceSen())
						.param("deposit", DEPOSIT_SEN)
						.query(Long.class)
						.single();
			}));
		}
		catch (DataIntegrityViolationException | PessimisticLockingFailureException ex) {
			return Optional.empty();
		}
	}

}
