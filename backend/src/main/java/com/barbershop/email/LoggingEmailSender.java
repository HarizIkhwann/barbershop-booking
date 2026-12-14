package com.barbershop.email;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Stands in until an email provider is chosen. Nothing is delivered. */
@Component
class LoggingEmailSender implements EmailSender {

	private static final Logger log = LoggerFactory.getLogger(LoggingEmailSender.class);

	private final boolean logBody;

	LoggingEmailSender(@Value("${app.log-email-body:false}") boolean logBody) {
		this.logBody = logBody;
	}

	@Override
	public void send(String to, String subject, String body) {
		if (logBody) {
			log.info("Email not sent (no provider yet)\nTo: {}\nSubject: {}\n{}", to, subject, body);
		}
		else {
			log.warn("Email not sent: no provider yet");
		}
	}

}
