package com.barbershop.email;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnExpression;
import org.springframework.stereotype.Component;

/** Used when no email API key is set (local development, tests). Nothing is delivered. */
@Component
@ConditionalOnExpression("'${app.email.brevo-api-key:}'.isBlank()")
class LoggingEmailSender implements EmailSender {

	private static final Logger log = LoggerFactory.getLogger(LoggingEmailSender.class);

	private final boolean logBody;

	LoggingEmailSender(@Value("${app.log-email-body:false}") boolean logBody) {
		this.logBody = logBody;
	}

	@Override
	public void send(String to, String subject, String body) {
		if (logBody) {
			log.info("Email not sent (no email API key set)\nTo: {}\nSubject: {}\n{}", to, subject, body);
		}
		else {
			log.warn("Email not sent: no email API key set");
		}
	}

}
