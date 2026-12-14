package com.barbershop.payment;

import com.stripe.exception.SignatureVerificationException;
import com.stripe.net.Webhook;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
class StripeWebhookController {

	/** How old a signed message may be, to stop replays. */
	private static final long TOLERANCE_SECONDS = 300;

	private final PaymentEvents events;

	private final String webhookSecret;

	StripeWebhookController(PaymentEvents events, @Value("${stripe.webhook-secret}") String webhookSecret) {
		this.events = events;
		this.webhookSecret = webhookSecret;
	}

	/** Takes the body as text: the signature covers exactly what Stripe sent. */
	@PostMapping("/api/payments/stripe/webhook")
	void receive(@RequestBody String payload,
			@RequestHeader(name = "Stripe-Signature", defaultValue = "") String signature) {
		if (webhookSecret.isBlank()) {
			throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Webhook secret is not set");
		}
		try {
			Webhook.Signature.verifyHeader(payload, signature, webhookSecret, TOLERANCE_SECONDS);
		}
		catch (SignatureVerificationException ex) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Bad signature");
		}
		events.handle(payload);
	}

}
