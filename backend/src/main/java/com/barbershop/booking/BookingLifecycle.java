package com.barbershop.booking;

import java.time.Clock;
import java.time.OffsetDateTime;

import com.barbershop.booking.BookingRepository.Held;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Moves a booking on once Stripe has answered. */
@Service
public class BookingLifecycle {

	private final BookingRepository repository;

	private final ApplicationEventPublisher events;

	private final Clock clock;

	private final String baseUrl;

	BookingLifecycle(BookingRepository repository, ApplicationEventPublisher events, Clock clock,
			@Value("${app.base-url}") String baseUrl) {
		this.repository = repository;
		this.events = events;
		this.clock = clock;
		this.baseUrl = baseUrl;
	}

	/**
	 * Confirms a paid booking. A payment that arrives after the hold ran out still counts if the time is free.
	 * Returns false when it is not, so the deposit must be refunded by hand.
	 */
	@Transactional(propagation = Propagation.MANDATORY)
	public boolean confirm(long bookingId) {
		Held booking = repository.lock(bookingId);
		if (!booking.status().equals("PENDING_PAYMENT") && !booking.status().equals("EXPIRED")) {
			return true;
		}
		if (booking.status().equals("EXPIRED")
				&& taken(bookingId, booking.barberId(), booking.startsAt(), booking.endsAt())) {
			return false;
		}

		// The first token was never shown to anyone. This one goes into the email.
		String token = ManageTokens.create();
		repository.confirm(bookingId, ManageTokens.hash(token));
		events.publishEvent(repository.confirmation(bookingId, baseUrl + "/manage/" + token));
		return true;
	}

	/** Frees the time of an unpaid booking. */
	@Transactional
	public void release(long bookingId) {
		repository.expireIfPending(bookingId);
	}

	private boolean taken(long bookingId, long barberId, OffsetDateTime from, OffsetDateTime to) {
		repository.expireStaleHolds(barberId, OffsetDateTime.now(clock), from, to);
		return repository.overlaps(bookingId, barberId, from, to);
	}

}
