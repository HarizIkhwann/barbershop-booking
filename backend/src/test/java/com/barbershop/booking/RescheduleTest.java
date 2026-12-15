package com.barbershop.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;

import com.barbershop.TestcontainersConfiguration;
import com.barbershop.ratelimit.RateLimiter;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.MockMvc;

/** Moving a confirmed booking from its secret link. Commits for real, so two moves can race. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class RescheduleTest {

	/** Monday 4 January 2027, 09:00 in the shop. Tests move it to sit right on the 24 hour line. */
	static final Instant START_OF_TEST = Instant.parse("2027-01-04T01:00:00Z");

	static final AtomicReference<Instant> NOW = new AtomicReference<>(START_OF_TEST);

	/** Thursday 7 January, 14:00 in the shop. */
	static final String BOOKED = "2027-01-07T14:00:00+08:00";

	@TestBean(name = "shopClock")
	Clock clock;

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

	final AtomicInteger tokens = new AtomicInteger();

	long ali;

	long service;

	@BeforeEach
	void shop() {
		empty();
		NOW.set(START_OF_TEST);
		limiter.reset();
		long staff = jdbc.queryForObject(
				"INSERT INTO staff_user (email, password_hash, role) VALUES ('ali@example.com', 'x', 'BARBER') RETURNING id",
				Long.class);
		ali = jdbc.queryForObject("INSERT INTO barber (staff_user_id, display_name) VALUES (?, 'Ali') RETURNING id",
				Long.class, staff);
		for (int weekday = 1; weekday <= 7; weekday++) {
			jdbc.update("INSERT INTO working_hours (barber_id, weekday, start_time, end_time) "
					+ "VALUES (?, ?, '10:00', '18:00')", ali, weekday);
		}
		service = jdbc.queryForObject(
				"INSERT INTO service (name, duration_min, price_sen) VALUES ('Haircut', 30, 2500) RETURNING id",
				Long.class);
	}

	@AfterEach
	void empty() {
		jdbc.execute("TRUNCATE payment, webhook_event, booking, time_off, working_hours, service, barber, staff_user "
				+ "RESTART IDENTITY CASCADE");
	}

	@Test
	void theManagePageSaysWhetherItCanBeMoved() throws Exception {
		String token = booking("CONFIRMED", BOOKED);

		assertThat(read(token).body()).contains("\"canReschedule\":true", "\"rescheduled\":false");
	}

	@Test
	void movesTheBookingToAnotherTime() throws Exception {
		String token = booking("CONFIRMED", BOOKED);

		var response = move(token, "2027-01-08T11:00:00+08:00");

		assertThat(response.status()).isEqualTo(200);
		assertThat(response.body()).contains("\"startsAt\":\"2027-01-08T11:00:00+08:00\"", "\"rescheduled\":true",
				"\"canReschedule\":false");
		assertThat(startsAt()).isEqualTo(Instant.parse("2027-01-08T03:00:00Z"));
		assertThat(jdbc.queryForObject("SELECT ends_at FROM booking", java.time.OffsetDateTime.class).toInstant())
			.isEqualTo(Instant.parse("2027-01-08T03:30:00Z"));
		assertThat(jdbc.queryForObject("SELECT status FROM booking", String.class)).isEqualTo("CONFIRMED");
	}

	@Test
	void aBookingCanMoveByAQuarterHourOverItsOwnTime() throws Exception {
		String token = booking("CONFIRMED", BOOKED);

		assertThat(read(token, "/slots?date=2027-01-07").body()).contains("2027-01-07T14:00:00+08:00",
				"2027-01-07T14:15:00+08:00");
		assertThat(move(token, "2027-01-07T14:15:00+08:00").status()).isEqualTo(200);
		assertThat(startsAt()).isEqualTo(Instant.parse("2027-01-07T06:15:00Z"));
	}

	@Test
	void exactlyTwentyFourHoursBeforeIsStillAllowedAndOneMinuteLaterIsNot() throws Exception {
		String token = booking("CONFIRMED", BOOKED);

		NOW.set(Instant.parse("2027-01-06T06:00:00Z")); // 24 hours before 14:00
		assertThat(read(token).body()).contains("\"canReschedule\":true");

		NOW.set(Instant.parse("2027-01-06T06:01:00Z"));
		assertThat(read(token).body()).contains("\"canReschedule\":false");
		var late = move(token, "2027-01-08T11:00:00+08:00");
		assertThat(late.status()).isEqualTo(422);
		assertThat(late.body()).contains("too_late");
		assertThat(read(token, "/slots?date=2027-01-08").status()).isEqualTo(422);
		assertThat(startsAt()).isEqualTo(Instant.parse("2027-01-07T06:00:00Z"));

		NOW.set(Instant.parse("2027-01-06T06:00:00Z"));
		assertThat(move(token, "2027-01-08T11:00:00+08:00").status()).isEqualTo(200);
	}

	@Test
	void aBookingMovesOnlyOnce() throws Exception {
		String token = booking("CONFIRMED", BOOKED);
		move(token, "2027-01-08T11:00:00+08:00");

		var second = move(token, "2027-01-09T11:00:00+08:00");

		assertThat(second.status()).isEqualTo(422);
		assertThat(second.body()).contains("already_rescheduled");
		assertThat(startsAt()).isEqualTo(Instant.parse("2027-01-08T03:00:00Z"));
	}

	@Test
	void theSameRequestAgainChangesNothing() throws Exception {
		String token = booking("CONFIRMED", BOOKED);
		move(token, "2027-01-08T11:00:00+08:00");
		var movedAt = jdbc.queryForObject("SELECT rescheduled_at FROM booking", java.time.OffsetDateTime.class);

		var again = move(token, "2027-01-08T11:00:00+08:00");

		assertThat(again.status()).isEqualTo(200);
		assertThat(jdbc.queryForObject("SELECT rescheduled_at FROM booking", java.time.OffsetDateTime.class))
			.isEqualTo(movedAt);
	}

	@Test
	void aTakenTimeIsRefusedAndNothingMoves() throws Exception {
		String token = booking("CONFIRMED", BOOKED);
		booking("CONFIRMED", "2027-01-08T10:45:00+08:00"); // 10:45 to 11:15 blocks an 11:00 start

		var response = move(token, "2027-01-08T11:00:00+08:00");

		assertThat(response.status()).isEqualTo(409);
		assertThat(response.body()).contains("slot_taken");
		assertThat(jdbc.queryForObject("SELECT rescheduled_at IS NULL FROM booking WHERE id = 1", Boolean.class))
			.isTrue();
		assertThat(startsAt()).isEqualTo(Instant.parse("2027-01-07T06:00:00Z"));
	}

	@Test
	void anUnpaidHoldThatRanOutDoesNotBlock() throws Exception {
		String token = booking("CONFIRMED", BOOKED);
		jdbc.update("""
				INSERT INTO booking (barber_id, service_id, customer_name, phone, email, starts_at, ends_at, status,
				                     hold_expires_at, manage_token_hash, price_sen, deposit_sen)
				VALUES (?, ?, 'Hold', '0123456789', 'h@example.com', '2027-01-08T11:00:00+08', '2027-01-08T11:30:00+08',
				        'PENDING_PAYMENT', '2027-01-04T00:59:00Z', 'hold-hash', 2500, 1000)
				""", ali, service);

		assertThat(move(token, "2027-01-08T11:00:00+08:00").status()).isEqualTo(200);
	}

	@Test
	void timesTheShopDoesNotOfferAreRefused() throws Exception {
		String token = booking("CONFIRMED", BOOKED);

		for (String time : List.of("2027-01-08T11:05:00+08:00", // off the 15 minute grid
				"2027-01-08T09:30:00+08:00", // before the shift
				"2027-01-08T17:45:00+08:00", // would end after the shift
				"2027-01-03T11:00:00+08:00", // in the past
				"2027-01-30T11:00:00+08:00", // beyond 14 days
				BOOKED)) { // the time it already has
			var response = move(token, time);
			assertThat(response.status()).as(time).isEqualTo(422);
			assertThat(response.body()).as(time).contains("not_available");
		}
		assertThat(startsAt()).isEqualTo(Instant.parse("2027-01-07T06:00:00Z"));
		assertThat(jdbc.queryForObject("SELECT rescheduled_at IS NULL FROM booking", Boolean.class)).isTrue();
	}

	@Test
	void onlyAConfirmedBookingCanMove() throws Exception {
		for (String status : List.of("PENDING_PAYMENT", "EXPIRED", "COMPLETED", "NO_SHOW")) {
			empty();
			shop();
			String token = booking(status, BOOKED);

			var response = move(token, "2027-01-08T11:00:00+08:00");

			assertThat(response.status()).as(status).isEqualTo(422);
			assertThat(response.body()).as(status).contains("not_confirmed");
		}
	}

	@Test
	void anUnknownLinkIsNotFound() throws Exception {
		assertThat(move("no-such-token", "2027-01-08T11:00:00+08:00").status()).isEqualTo(404);
		assertThat(read("no-such-token", "/slots?date=2027-01-08").status()).isEqualTo(404);
	}

	@Test
	void twoBookingsMovingIntoOneTimeGetOneWinner() throws Exception {
		String first = booking("CONFIRMED", "2027-01-07T14:00:00+08:00");
		String second = booking("CONFIRMED", "2027-01-07T15:00:00+08:00");

		var results = IntStream.range(0, 2).parallel().mapToObj(i -> {
			try {
				return move(i == 0 ? first : second, "2027-01-08T11:00:00+08:00").status();
			}
			catch (Exception ex) {
				throw new IllegalStateException(ex);
			}
		}).toList();

		assertThat(results).containsExactlyInAnyOrder(200, 409);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM booking WHERE starts_at = '2027-01-08T11:00:00+08'",
				Integer.class))
			.isEqualTo(1);
	}

	private record Reply(int status, String body) {
	}

	/** Inserts a booking and returns its secret link token. */
	private String booking(String status, String startsAt) {
		String token = "token-" + tokens.incrementAndGet();
		jdbc.update("""
				INSERT INTO booking (barber_id, service_id, customer_name, phone, email, starts_at, ends_at, status,
				                     manage_token_hash, price_sen, deposit_sen)
				VALUES (?, ?, 'Guest', '0123456789', 'guest@example.com', ?::timestamptz,
				        ?::timestamptz + interval '30 minutes', ?, ?, 2500, 1000)
				""", ali, service, startsAt, startsAt, status, ManageTokens.hash(token));
		return token;
	}

	private Instant startsAt() {
		return jdbc.queryForObject("SELECT starts_at FROM booking WHERE id = 1", java.time.OffsetDateTime.class)
			.withOffsetSameInstant(ZoneOffset.UTC)
			.toInstant();
	}

	private Reply read(String token) throws Exception {
		return read(token, "");
	}

	private Reply read(String token, String suffix) throws Exception {
		var response = mvc.perform(get("/api/manage/" + token + suffix)).andReturn().getResponse();
		return new Reply(response.getStatus(), response.getContentAsString());
	}

	private Reply move(String token, String startsAt) throws Exception {
		var response = mvc
			.perform(post("/api/manage/" + token + "/reschedule").contentType(MediaType.APPLICATION_JSON)
				.content("{\"startsAt\":\"%s\"}".formatted(startsAt)))
			.andReturn()
			.getResponse();
		return new Reply(response.getStatus(), response.getContentAsString());
	}

}
