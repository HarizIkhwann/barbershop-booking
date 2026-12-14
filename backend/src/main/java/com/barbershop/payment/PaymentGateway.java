package com.barbershop.payment;

/** The card payment provider. An interface so the provider can change, and so tests need no network. */
public interface PaymentGateway {

	record Checkout(long bookingId, String email, int amountSen, String description) {
	}

	record CheckoutPage(String sessionId, String url) {
	}

	/** False until the provider's keys are set. */
	boolean isConfigured();

	CheckoutPage createCheckout(Checkout checkout);

	/** Stops an unpaid session from being paid. */
	void expire(String sessionId);

}
