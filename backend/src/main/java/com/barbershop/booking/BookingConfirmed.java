package com.barbershop.booking;

import java.time.OffsetDateTime;

/** Published when a deposit is verified. The manage link exists only here and in the email. */
public record BookingConfirmed(String email, String customerName, String serviceName, String barberName,
		OffsetDateTime startsAt, String manageUrl) {
}
