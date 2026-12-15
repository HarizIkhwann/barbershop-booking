package com.barbershop.email;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class BrevoEmailSenderTest {

	private static final String URL = "https://api.brevo.com/v3/smtp/email";

	private MockRestServiceServer server;

	private BrevoEmailSender sender;

	@BeforeEach
	void setUp() {
		RestClient.Builder builder = RestClient.builder().baseUrl(URL).defaultHeader("api-key", "test-key");
		server = MockRestServiceServer.bindTo(builder).build();
		sender = new BrevoEmailSender(builder.build(), "shop@example.com", "Barbershop");
	}

	@Test
	void postsTheMessageToBrevoWithTheApiKey() {
		server.expect(requestTo(URL))
			.andExpect(method(HttpMethod.POST))
			.andExpect(header("api-key", "test-key"))
			.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
			.andExpect(jsonPath("$.sender.email").value("shop@example.com"))
			.andExpect(jsonPath("$.sender.name").value("Barbershop"))
			.andExpect(jsonPath("$.to[0].email").value("guest@example.com"))
			.andExpect(jsonPath("$.subject").value("Your booking"))
			.andExpect(jsonPath("$.textContent").value("Hello"))
			.andRespond(withSuccess("{\"messageId\":\"<1@brevo>\"}", MediaType.APPLICATION_JSON));

		sender.send("guest@example.com", "Your booking", "Hello");

		server.verify();
	}

	@Test
	void aRefusalFailsWithTheStatusOnly() {
		server.expect(requestTo(URL))
			.andRespond(withStatus(HttpStatus.UNAUTHORIZED).body("{\"message\":\"guest@example.com is not allowed\"}")
				.contentType(MediaType.APPLICATION_JSON));

		assertThatThrownBy(() -> sender.send("guest@example.com", "s", "link: https://x/manage/secret"))
			.isInstanceOf(IllegalStateException.class)
			.hasMessage("Brevo refused the email with status 401");
	}

	@Test
	void aProviderOutageFailsToo() {
		server.expect(requestTo(URL)).andRespond(withServerError());

		assertThatThrownBy(() -> sender.send("guest@example.com", "s", "b")).isInstanceOf(IllegalStateException.class)
			.hasMessage("Brevo refused the email with status 500");
	}

	@Test
	void refusesToStartWithoutASenderAddress() {
		assertThatThrownBy(() -> new BrevoEmailSender(RestClient.create(), " ", "Barbershop"))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("EMAIL_FROM_ADDRESS");
	}

	private final ApplicationContextRunner contexts = new ApplicationContextRunner()
		.withUserConfiguration(BrevoEmailSender.class, LoggingEmailSender.class);

	@Test
	void logsOnlyWhenThereIsNoApiKey() {
		contexts.run(context -> {
			assertThat(context).hasSingleBean(EmailSender.class);
			assertThat(context.getBean(EmailSender.class)).isInstanceOf(LoggingEmailSender.class);
		});
		contexts.withPropertyValues("app.email.brevo-api-key=").run(context -> {
			assertThat(context.getBean(EmailSender.class)).isInstanceOf(LoggingEmailSender.class);
		});
	}

	@Test
	void sendsThroughBrevoWhenAnApiKeyIsSet() {
		contexts.withPropertyValues("app.email.brevo-api-key=abc", "app.email.from-address=shop@example.com")
			.run(context -> {
				assertThat(context).hasSingleBean(EmailSender.class);
				assertThat(context.getBean(EmailSender.class)).isInstanceOf(BrevoEmailSender.class);
			});
	}

	@Test
	void anApiKeyWithoutASenderAddressStopsStartup() {
		contexts.withPropertyValues("app.email.brevo-api-key=abc").run(context -> assertThat(context).hasFailed());
	}

}
