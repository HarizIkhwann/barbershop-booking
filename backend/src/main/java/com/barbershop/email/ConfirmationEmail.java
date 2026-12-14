package com.barbershop.email;

import java.time.Clock;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

import com.barbershop.booking.BookingConfirmed;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
class ConfirmationEmail {

	private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy, h:mm a",
			Locale.ENGLISH);

	private static final Logger log = LoggerFactory.getLogger(ConfirmationEmail.class);

	private final EmailSender sender;

	private final Clock clock;

	ConfirmationEmail(EmailSender sender, Clock clock) {
		this.sender = sender;
		this.clock = clock;
	}

	/** Runs only once the booking is saved, so a failed email cannot undo a paid booking. */
	@TransactionalEventListener
	void send(BookingConfirmed booking) {
		String when = booking.startsAt().atZoneSameInstant(clock.getZone()).format(WHEN);
		try {
			sender.send(booking.email(), "Your booking on " + when, """
					Hi %s,

					Your %s with %s is booked for %s.
					We received your RM10 deposit. It comes off the price on the day.

					Your booking: %s
					Keep this link private.
					""".formatted(booking.customerName(), booking.serviceName(), booking.barberName(), when,
					booking.manageUrl()));
		}
		catch (RuntimeException ex) {
			log.error("Could not send a confirmation email", ex);
		}
	}

}
