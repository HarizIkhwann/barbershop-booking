package com.barbershop.payment;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import com.stripe.exception.StripeException;
import com.stripe.model.checkout.Session;
import com.stripe.net.RequestOptions;
import com.stripe.param.checkout.SessionCreateParams;
import com.stripe.param.checkout.SessionExpireParams;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
class StripePaymentGateway implements PaymentGateway {

	/** Stripe's minimum is 30 minutes. The expiry job ends the session sooner. */
	private static final Duration SESSION_LIFE = Duration.ofMinutes(31);

	private final String secretKey;

	private final String baseUrl;

	StripePaymentGateway(@Value("${stripe.secret-key}") String secretKey, @Value("${app.base-url}") String baseUrl) {
		this.secretKey = secretKey;
		this.baseUrl = baseUrl;
	}

	@Override
	public boolean isConfigured() {
		return !secretKey.isBlank();
	}

	@Override
	public CheckoutPage createCheckout(Checkout checkout) {
		var params = SessionCreateParams.builder()
				.setMode(SessionCreateParams.Mode.PAYMENT)
				// These three come from the Stripe integration plan for a redirect to their hosted page.
				.setUiMode(SessionCreateParams.UiMode.HOSTED_PAGE)
				.setOriginContext(SessionCreateParams.OriginContext.WEB)
				.setIntegrationIdentifier("hosted_web_0001")
				// The deposit is RM10 for everyone, so no conversion to the card's currency.
				.setAdaptivePricing(SessionCreateParams.AdaptivePricing.builder().setEnabled(false).build())
				.setClientReferenceId(Long.toString(checkout.bookingId()))
				.addAllowedPaymentMethodType(SessionCreateParams.AllowedPaymentMethodType.CARD)
				.setCustomerEmail(checkout.email())
				.setSuccessUrl(baseUrl + "/booking/success?session_id={CHECKOUT_SESSION_ID}")
				.setCancelUrl(baseUrl + "/booking/cancelled")
				.setExpiresAt(Instant.now().plus(SESSION_LIFE).getEpochSecond())
				.addLineItem(SessionCreateParams.LineItem.builder()
						.setQuantity(1L)
						.setPriceData(SessionCreateParams.LineItem.PriceData.builder()
								.setCurrency("myr")
								.setUnitAmount((long) checkout.amountSen())
								.setProductData(SessionCreateParams.LineItem.PriceData.ProductData.builder()
										.setName(checkout.description())
										.build())
								.build())
						.build())
				.build();
		try {
			// The key lets the library retry a dropped request without creating a second session.
			Session session = Session.create(params, RequestOptions.builder()
					.setApiKey(secretKey)
					.setIdempotencyKey(UUID.randomUUID().toString())
					.setMaxNetworkRetries(2)
					.build());
			return new CheckoutPage(session.getId(), session.getUrl());
		}
		catch (StripeException ex) {
			throw new IllegalStateException("Stripe did not create a checkout session", ex);
		}
	}

	@Override
	public void expire(String sessionId) {
		try {
			Session.retrieve(sessionId, options()).expire(SessionExpireParams.builder().build(), options());
		}
		catch (StripeException ex) {
			throw new IllegalStateException("Stripe did not expire the session", ex);
		}
	}

	private RequestOptions options() {
		return RequestOptions.builder().setApiKey(secretKey).build();
	}

}
