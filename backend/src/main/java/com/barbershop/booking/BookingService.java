package com.barbershop.booking;

import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Optional;

import com.barbershop.availability.AvailabilityService;
import com.barbershop.booking.BookingRepository.Offer;
import com.barbershop.payment.PaymentGateway;
import com.barbershop.payment.PaymentRepository;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpStatus;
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

	private static final Logger log = LoggerFactory.getLogger(BookingService.class);

	private final BookingRepository bookingRepository;

	private final PaymentRepository paymentRepository;

	private final TransactionTemplate transaction;

	private final AvailabilityService availability;

	private final BookingLifecycle lifecycle;

	private final PaymentGateway payments;

	private final Clock clock;

	BookingService(BookingRepository bookingRepository, PaymentRepository paymentRepository,
			TransactionTemplate transaction, AvailabilityService availability,
			BookingLifecycle lifecycle, PaymentGateway payments, Clock clock) {
		this.bookingRepository = bookingRepository;
		this.paymentRepository = paymentRepository;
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
		Offer offer = bookingRepository.offer(request.serviceId());

		// With "anyone free", someone else may take the first barber between the check and the insert.
		long bookingId = barbers.stream()
				.map(barber -> hold(barber, offer, request))
				.flatMap(Optional::stream)
				.findFirst()
				.orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT, "That time is taken"));

		try {
			var page = payments.createCheckout(new PaymentGateway.Checkout(bookingId, request.email().strip(),
					DEPOSIT_SEN, "Deposit for " + offer.name()));
			paymentRepository.insertPending(bookingId, page.sessionId(), DEPOSIT_SEN);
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
		int waiting = bookingRepository.countUnpaidHolds(OffsetDateTime.now(clock), request.email().strip(),
				request.phone().replaceAll("[ -]", ""));
		if (waiting >= UNPAID_HOLDS) {
			throw new TooManyUnpaidHolds();
		}
	}

	private Optional<Long> hold(long barberId, Offer offer, NewBooking request) {
		OffsetDateTime from = request.startsAt();
		OffsetDateTime to = from.plusMinutes(offer.durationMin());
		try {
			return Optional.of(transaction.execute(status -> {
				bookingRepository.expireStaleHolds(barberId, OffsetDateTime.now(clock), from, to);
				return bookingRepository.insertHold(barberId, request.serviceId(), request.name().strip(),
						request.phone().strip(), request.email().strip(), from, to, OffsetDateTime.now(clock).plus(HOLD),
						ManageTokens.hash(ManageTokens.create()), offer.priceSen(), DEPOSIT_SEN);
			}));
		}
		catch (DataIntegrityViolationException | PessimisticLockingFailureException ex) {
			return Optional.empty();
		}
	}

}
