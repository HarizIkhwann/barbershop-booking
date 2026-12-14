package com.barbershop.booking;

import java.time.Clock;
import java.time.OffsetDateTime;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Moves a booking on once Stripe has answered. */
@Service
public class BookingLifecycle {

	private final JdbcClient jdbc;

	private final ApplicationEventPublisher events;

	private final Clock clock;

	private final String baseUrl;

	BookingLifecycle(JdbcClient jdbc, ApplicationEventPublisher events, Clock clock,
			@Value("${app.base-url}") String baseUrl) {
		this.jdbc = jdbc;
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
		record Held(String status, long barberId, OffsetDateTime startsAt, OffsetDateTime endsAt) {
		}
		Held booking = jdbc.sql("SELECT status, barber_id, starts_at, ends_at FROM booking WHERE id = :id FOR UPDATE")
				.param("id", bookingId)
				.query((rs, i) -> new Held(rs.getString("status"), rs.getLong("barber_id"),
						rs.getObject("starts_at", OffsetDateTime.class),
						rs.getObject("ends_at", OffsetDateTime.class)))
				.single();
		if (!booking.status().equals("PENDING_PAYMENT") && !booking.status().equals("EXPIRED")) {
			return true;
		}
		if (booking.status().equals("EXPIRED")
				&& taken(bookingId, booking.barberId(), booking.startsAt(), booking.endsAt())) {
			return false;
		}

		// The first token was never shown to anyone. This one goes into the email.
		String token = ManageTokens.create();
		jdbc.sql("""
				UPDATE booking SET status = 'CONFIRMED', hold_expires_at = NULL, manage_token_hash = :hash
				WHERE id = :id
				""")
				.param("hash", ManageTokens.hash(token))
				.param("id", bookingId)
				.update();
		events.publishEvent(jdbc.sql("""
				SELECT b.email, b.customer_name, s.name AS service, br.display_name AS barber, b.starts_at
				FROM booking b JOIN service s ON s.id = b.service_id JOIN barber br ON br.id = b.barber_id
				WHERE b.id = :id
				""")
				.param("id", bookingId)
				.query((rs, i) -> new BookingConfirmed(rs.getString("email"), rs.getString("customer_name"),
						rs.getString("service"), rs.getString("barber"),
						rs.getObject("starts_at", OffsetDateTime.class), baseUrl + "/manage/" + token))
				.single());
		return true;
	}

	/** Frees the time of an unpaid booking. */
	@Transactional
	public void release(long bookingId) {
		jdbc.sql("UPDATE booking SET status = 'EXPIRED' WHERE id = :id AND status = 'PENDING_PAYMENT'")
				.param("id", bookingId)
				.update();
	}

	private boolean taken(long bookingId, long barberId, OffsetDateTime from, OffsetDateTime to) {
		expireStaleHolds(barberId, from, to);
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

	/**
	 * The database's no-overlap rule cannot read the clock, so holds that ran out must be marked before
	 * anything else can use their time.
	 */
	void expireStaleHolds(long barberId, OffsetDateTime from, OffsetDateTime to) {
		jdbc.sql("""
				UPDATE booking SET status = 'EXPIRED'
				WHERE barber_id = :barber AND status = 'PENDING_PAYMENT' AND hold_expires_at <= :now
				  AND starts_at < :to AND ends_at > :from
				""")
				.param("barber", barberId)
				.param("now", OffsetDateTime.now(clock))
				.param("from", from)
				.param("to", to)
				.update();
	}

}
