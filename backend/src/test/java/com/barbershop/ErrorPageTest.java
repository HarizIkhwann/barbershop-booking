package com.barbershop;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;

@Import(TestcontainersConfiguration.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ErrorPageTest {

	@LocalServerPort
	int port;

	@Test
	void errorPageIsNotBehindLogin() throws Exception {
		var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/error")).build();
		var response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.discarding());

		assertThat(response.statusCode()).isNotIn(401, 403);
	}

}
