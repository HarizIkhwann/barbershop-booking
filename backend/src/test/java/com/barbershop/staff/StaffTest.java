package com.barbershop.staff;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.time.Clock;
import java.time.Instant;
import java.util.List;

import com.barbershop.TestcontainersConfiguration;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.convention.TestBean;

/** A barber's login, day and closing, as a real shop would run it: nothing masked, no sample bookings. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class StaffTest extends StaffSupport {

	@TestBean(name = "shopClock")
	Clock shopClock;

	static Clock shopClock() {
		return clock();
	}

	@Autowired
	PasswordEncoder passwords;

	long ali;

	long siva;

	@BeforeEach
	void shop() {
		ali = barber("ali@example.com", "Ali");
		siva = barber("siva@example.com", "Siva");
		jdbc.update("INSERT INTO service (name, duration_min, price_sen) VALUES ('Haircut', 30, 2500)");
	}

	@Test
	void aBarberLogsInAndOut() throws Exception {
		assertThat(read("/api/staff/me")).satisfies(reply -> {
			assertThat(reply.status()).isEqualTo(401);
			assertThat(reply.body()).contains("unauthorized");
		});

		var reply = login("Ali@example.com", "secret-password");

		assertThat(reply.status()).isEqualTo(200);
		assertThat(reply.body()).isEqualTo("{\"name\":\"Ali\"}");
		assertThat(read("/api/staff/me").body()).contains("Ali");
		assertThat(write("/api/staff/logout", "").status()).isEqualTo(204);
		assertThat(read("/api/staff/me").status()).isEqualTo(401);
	}

	@Test
	void aWrongLoginSaysNothingAboutWhy() throws Exception {
		jdbc.update("UPDATE barber SET active = false WHERE id = ?", siva);

		for (var attempt : List.of(List.of("ali@example.com", "wrong"), List.of("nobody@example.com", "secret-password"),
				List.of("siva@example.com", "secret-password"))) {
			var reply = login(attempt.get(0), attempt.get(1));
			assertThat(reply.status()).as(attempt.get(0)).isEqualTo(401);
			assertThat(reply.body()).isEqualTo("{\"code\":\"bad_login\"}");
		}
	}

	@Test
	void theEleventhLoginAttemptIsStopped() throws Exception {
		for (int i = 0; i < 10; i++) {
			assertThat(login("ali@example.com", "wrong").status()).isEqualTo(401);
		}

		assertThat(login("ali@example.com", "secret-password").status()).isEqualTo(429);
	}

	@Test
	void staffRequestsNeedTheCsrfToken() throws Exception {
		assertThat(send(post("/api/staff/login").param("email", "ali@example.com")
			.param("password", "secret-password")).status()).isNotEqualTo(200);

		long booking = booking(ali, "CONFIRMED", "2027-01-07T11:00:00+08:00");
		login("ali@example.com", "secret-password");

		assertThat(send(post("/api/staff/bookings/" + booking + "/close").contentType("application/json")
			.content("{\"status\":\"COMPLETED\"}")).status()).isEqualTo(403);
		assertThat(status(booking)).isEqualTo("CONFIRMED");
	}

	@Test
	void theDayShowsOnlyThisBarbersBookings() throws Exception {
		booking(ali, "CONFIRMED", "2027-01-07T11:00:00+08:00");
		booking(ali, "CONFIRMED", "2027-01-07T16:00:00+08:00");
		booking(ali, "EXPIRED", "2027-01-07T12:00:00+08:00");
		booking(ali, "CONFIRMED", "2027-01-08T11:00:00+08:00");
		booking(siva, "CONFIRMED", "2027-01-07T13:00:00+08:00");
		login("ali@example.com", "secret-password");

		String today = read("/api/staff/bookings").body();

		assertThat(today).contains("\"date\":\"2027-01-07\"", "2027-01-07T11:00:00+08:00",
				"\"actions\":[\"COMPLETED\",\"NO_SHOW\"]", "2027-01-07T16:00:00+08:00", "\"actions\":[]",
				"\"customerName\":\"Aina binti Rahman\"", "\"phone\":\"012-345 6789\"", "guest@example.com")
			.doesNotContain("2027-01-07T12:00", "2027-01-07T13:00", "2027-01-08");
		assertThat(read("/api/staff/bookings?date=2027-01-08").body()).contains("2027-01-08T11:00:00+08:00");
	}

	@Test
	void aStartedBookingIsClosedAndCanBeSwappedThatDay() throws Exception {
		long booking = booking(ali, "CONFIRMED", "2027-01-07T11:00:00+08:00");
		login("ali@example.com", "secret-password");

		var reply = close(booking, "COMPLETED");

		assertThat(reply.status()).isEqualTo(200);
		assertThat(reply.body()).contains("\"status\":\"COMPLETED\"", "\"actions\":[\"NO_SHOW\"]");
		assertThat(close(booking, "NO_SHOW").status()).isEqualTo(200);
		assertThat(status(booking)).isEqualTo("NO_SHOW");

		NOW.set(Instant.parse("2027-01-07T15:59:00Z")); // 23:59 the same day
		assertThat(close(booking, "COMPLETED").status()).isEqualTo(200);

		NOW.set(Instant.parse("2027-01-07T16:00:00Z")); // midnight
		var late = close(booking, "NO_SHOW");
		assertThat(late.status()).isEqualTo(422);
		assertThat(late.body()).contains("final");
		assertThat(close(booking, "COMPLETED").status()).as("asking for what it already is").isEqualTo(200);
		assertThat(status(booking)).isEqualTo("COMPLETED");
	}

	@Test
	void anOldBookingCanStillBeClosedOnce() throws Exception {
		long booking = booking(ali, "CONFIRMED", "2027-01-05T11:00:00+08:00");
		login("ali@example.com", "secret-password");

		var reply = close(booking, "NO_SHOW");

		assertThat(reply.status()).isEqualTo(200);
		assertThat(reply.body()).contains("\"actions\":[]");
		assertThat(close(booking, "COMPLETED").status()).isEqualTo(422);
	}

	@Test
	void onlyAStartedConfirmedBookingCanBeClosed() throws Exception {
		long future = booking(ali, "CONFIRMED", "2027-01-07T14:15:00+08:00");
		long unpaid = booking(ali, "PENDING_PAYMENT", "2027-01-07T11:00:00+08:00");
		long expired = booking(ali, "EXPIRED", "2027-01-07T12:00:00+08:00");
		login("ali@example.com", "secret-password");

		assertThat(close(future, "COMPLETED").body()).contains("not_started");
		assertThat(close(unpaid, "COMPLETED").body()).contains("not_confirmed");
		assertThat(close(expired, "NO_SHOW").body()).contains("not_confirmed");
		assertThat(close(future, "EXPIRED").status()).isEqualTo(400);
		assertThat(List.of(status(future), status(unpaid), status(expired)))
			.containsExactly("CONFIRMED", "PENDING_PAYMENT", "EXPIRED");

		NOW.set(Instant.parse("2027-01-07T06:15:00Z")); // exactly the start
		assertThat(close(future, "COMPLETED").status()).isEqualTo(200);
	}

	@Test
	void anotherBarbersBookingIsNotFound() throws Exception {
		long booking = booking(siva, "CONFIRMED", "2027-01-07T11:00:00+08:00");
		login("ali@example.com", "secret-password");

		assertThat(close(booking, "COMPLETED").status()).isEqualTo(404);
		assertThat(close(999, "COMPLETED").status()).isEqualTo(404);
		assertThat(status(booking)).isEqualTo("CONFIRMED");
	}

	@Test
	void withoutTheDemoThereIsNoHintAndNoSampleBooking() throws Exception {
		assertThat(read("/api/staff/demo").status()).isEqualTo(204);
		login("ali@example.com", "secret-password");
		read("/api/staff/bookings");

		assertThat(jdbc.queryForObject("SELECT count(*) FROM booking", Integer.class)).isZero();
	}

	@Test
	void thereIsNoBuiltInLoginPage() throws Exception {
		for (String path : List.of("/login", "/logout", "/default-ui.css")) {
			var reply = read(path);
			assertThat(reply.status()).as(path).isEqualTo(403);
			assertThat(reply.body()).as(path).doesNotContain("<form");
		}
	}

	private long barber(String email, String name) {
		long staff = jdbc.queryForObject(
				"INSERT INTO staff_user (email, password_hash, role) VALUES (?, ?, 'BARBER') RETURNING id", Long.class,
				email, passwords.encode("secret-password"));
		return jdbc.queryForObject("INSERT INTO barber (staff_user_id, display_name) VALUES (?, ?) RETURNING id",
				Long.class, staff, name);
	}

	private long booking(long barber, String status, String startsAt) {
		return jdbc.queryForObject("""
				INSERT INTO booking (barber_id, service_id, customer_name, phone, email, starts_at, ends_at, status,
				                     manage_token_hash, price_sen, deposit_sen)
				VALUES (?, 1, 'Aina binti Rahman', '012-345 6789', 'guest@example.com', ?::timestamptz,
				        ?::timestamptz + interval '15 minutes', ?, gen_random_uuid()::text, 2500, 1000)
				RETURNING id
				""", Long.class, barber, startsAt, startsAt, status);
	}

	private Reply close(long booking, String outcome) throws Exception {
		return write("/api/staff/bookings/" + booking + "/close", "{\"status\":\"%s\"}".formatted(outcome));
	}

	private String status(long booking) {
		return jdbc.queryForObject("SELECT status FROM booking WHERE id = ?", String.class, booking);
	}

}
