package com.barbershop.staff;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.concurrent.atomic.AtomicReference;

import com.barbershop.ratelimit.RateLimiter;

import jakarta.servlet.http.Cookie;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * A shop with one barber, and a browser that logs in the way the page does: a session, and the CSRF cookie sent
 * back in a header. Nothing fakes the security chain.
 */
abstract class StaffSupport {

	/** Thursday 7 January 2027, 14:00 in the shop. */
	static final Instant START_OF_TEST = Instant.parse("2027-01-07T06:00:00Z");

	static final AtomicReference<Instant> NOW = new AtomicReference<>(START_OF_TEST);

	static Clock clock() {
		return new Clock() {
			@Override
			public ZoneId getZone() {
				return ZoneId.of("Asia/Kuala_Lumpur");
			}

			@Override
			public Clock withZone(ZoneId zone) {
				return this;
			}

			@Override
			public Instant instant() {
				return NOW.get();
			}
		};
	}

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	RateLimiter limiter;

	record Reply(int status, String body) {
	}

	private MockHttpSession session = new MockHttpSession();

	private String csrf;

	@BeforeEach
	void freshStart() {
		empty();
		NOW.set(START_OF_TEST);
		limiter.reset();
		session = new MockHttpSession();
		csrf = null;
	}

	@AfterEach
	void empty() {
		jdbc.execute("TRUNCATE payment, webhook_event, booking, time_off, working_hours, service, barber, staff_user "
				+ "RESTART IDENTITY CASCADE");
	}

	Reply read(String path) throws Exception {
		return send(get(path));
	}

	Reply write(String path, String json) throws Exception {
		return send(withToken(post(path).contentType(MediaType.APPLICATION_JSON).content(json)));
	}

	Reply replace(String path, String json) throws Exception {
		return send(withToken(put(path).contentType(MediaType.APPLICATION_JSON).content(json)));
	}

	Reply remove(String path) throws Exception {
		return send(withToken(delete(path)));
	}

	Reply login(String email, String password) throws Exception {
		return send(withToken(post("/api/staff/login").param("email", email).param("password", password)));
	}

	private MockHttpServletRequestBuilder withToken(MockHttpServletRequestBuilder request) throws Exception {
		if (csrf == null) {
			read("/api/staff/demo");
		}
		assertThat(csrf).as("CSRF cookie").isNotBlank();
		return request.cookie(new Cookie("XSRF-TOKEN", csrf)).header("X-XSRF-TOKEN", csrf);
	}

	Reply send(MockHttpServletRequestBuilder request) throws Exception {
		if (csrf != null) {
			request.cookie(new Cookie("XSRF-TOKEN", csrf));
		}
		var result = mvc.perform(request.session(session)).andReturn();
		var response = result.getResponse();
		var cookie = response.getCookie("XSRF-TOKEN");
		if (cookie != null) {
			csrf = cookie.getValue().isEmpty() ? null : cookie.getValue();
		}
		if (result.getRequest().getSession(false) instanceof MockHttpSession kept && !kept.isInvalid()) {
			session = kept;
		}
		else {
			session = new MockHttpSession();
		}
		return new Reply(response.getStatus(), response.getContentAsString());
	}

}
