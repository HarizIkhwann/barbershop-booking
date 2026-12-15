package com.barbershop.email;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/**
 * Sends through Brevo's HTTPS API, because the host blocks the SMTP ports. Used only when an API key is set.
 * Failures carry the HTTP status and nothing else: the answer can echo the recipient, and the body holds a secret
 * link.
 */
@Component
@ConditionalOnExpression("!'${app.email.brevo-api-key:}'.isBlank()")
class BrevoEmailSender implements EmailSender {

	private static final String ENDPOINT = "https://api.brevo.com/v3/smtp/email";

	/** The email goes out inside the Stripe webhook request, so a slow provider must not hold it open. */
	private static final Duration TIMEOUT = Duration.ofSeconds(5);

	private final RestClient client;

	private final String fromAddress;

	private final String fromName;

	@Autowired
	BrevoEmailSender(@Value("${app.email.brevo-api-key}") String apiKey,
			@Value("${app.email.from-address:}") String fromAddress,
			@Value("${app.email.from-name:Barbershop}") String fromName) {
		this(RestClient.builder()
			.requestFactory(withTimeouts())
			.baseUrl(ENDPOINT)
			.defaultHeader("api-key", apiKey)
			.build(), fromAddress, fromName);
	}

	BrevoEmailSender(RestClient client, String fromAddress, String fromName) {
		if (fromAddress == null || fromAddress.isBlank()) {
			throw new IllegalStateException("EMAIL_FROM_ADDRESS must be set when BREVO_API_KEY is set");
		}
		this.client = client;
		this.fromAddress = fromAddress;
		this.fromName = fromName;
	}

	private static SimpleClientHttpRequestFactory withTimeouts() {
		SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
		factory.setConnectTimeout(TIMEOUT);
		factory.setReadTimeout(TIMEOUT);
		return factory;
	}

	@Override
	public void send(String to, String subject, String body) {
		Map<String, Object> message = Map.of("sender", Map.of("name", fromName, "email", fromAddress), "to",
				List.of(Map.of("email", to)), "subject", subject, "textContent", body);
		try {
			client.post().contentType(MediaType.APPLICATION_JSON).body(message).retrieve().toBodilessEntity();
		}
		catch (RestClientResponseException ex) {
			throw new IllegalStateException("Brevo refused the email with status " + ex.getStatusCode().value());
		}
	}

}
