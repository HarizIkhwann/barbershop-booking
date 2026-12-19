package com.barbershop.staff;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.regex.Pattern;

import com.barbershop.TestcontainersConfiguration;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.convention.TestBean;

/** The owner: login, the fences between owner and barbers, the list of bookings, and moving one. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class OwnerTest extends StaffSupport {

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
		// Every day, 10:00 to 20:00, for both.
		jdbc.update("""
				INSERT INTO working_hours (barber_id, weekday, start_time, end_time)
				SELECT b.id, d, TIME '10:00', TIME '20:00' FROM barber b CROSS JOIN generate_series(1, 7) d
				""");
		jdbc.update("INSERT INTO staff_user (email, password_hash, role) VALUES ('owner@example.com', ?, 'ADMIN')",
				passwords.encode("secret-password"));
	}

	@Test
	void theOwnerLogsInAndOutAndIsToldApartFromABarber() throws Exception {
		var reply = login("Owner@example.com", "secret-password");

		assertThat(reply.status()).isEqualTo(200);
		assertThat(reply.body()).isEqualTo("{\"name\":\"Owner\"}");
		assertThat(read("/api/staff/me").body()).isEqualTo("{\"name\":\"Owner\",\"role\":\"owner\"}");
		assertThat(write("/api/staff/logout", "").status()).isEqualTo(204);
		assertThat(read("/api/staff/me").status()).isEqualTo(401);

		login("ali@example.com", "secret-password");
		assertThat(read("/api/staff/me").body()).isEqualTo("{\"name\":\"Ali\",\"role\":\"barber\"}");
	}

	@Test
	void aWrongOwnerPasswordIsRefusedLikeAnyOther() throws Exception {
		var reply = login("owner@example.com", "wrong");

		assertThat(reply.status()).isEqualTo(401);
		assertThat(reply.body()).isEqualTo("{\"code\":\"bad_login\"}");
	}

	@Test
	void ownerAndBarbersStayOutOfEachOthersScreens() throws Exception {
		long booking = booking(ali, "CONFIRMED", "2027-01-08T11:00:00+08:00");

		assertThat(read("/api/admin/bookings")).satisfies(reply -> {
			assertThat(reply.status()).isEqualTo(401);
			assertThat(reply.body()).contains("unauthorized");
		});

		login("ali@example.com", "secret-password");
		assertThat(read("/api/admin/bookings").status()).isEqualTo(403);
		assertThat(move(booking, "2027-01-08T12:00:00+08:00", ali).status()).isEqualTo(403);
		write("/api/staff/logout", "");

		login("owner@example.com", "secret-password");
		assertThat(read("/api/staff/bookings").status()).isEqualTo(403);
		assertThat(write("/api/staff/bookings/" + booking + "/close", "{\"status\":\"COMPLETED\"}").status())
			.isEqualTo(403);
		assertThat(read("/api/admin/bookings").status()).isEqualTo(200);
	}

	@Test
	void movingNeedsTheCsrfToken() throws Exception {
		long booking = booking(ali, "CONFIRMED", "2027-01-08T11:00:00+08:00");
		login("owner@example.com", "secret-password");

		var reply = send(post("/api/admin/bookings/" + booking + "/move").contentType("application/json")
			.content("{\"startsAt\":\"2027-01-08T12:00:00+08:00\",\"barberId\":" + ali + "}"));

		assertThat(reply.status()).isEqualTo(403);
		assertThat(startsAt(booking)).isEqualTo(Instant.parse("2027-01-08T03:00:00Z"));
	}

	@Test
	void theListIsTheNextFourteenDaysOfLiveBookingsEarliestFirst() throws Exception {
		booking(siva, "CONFIRMED", "2027-01-08T15:00:00+08:00", "Late Guest");
		booking(ali, "CONFIRMED", "2027-01-08T11:00:00+08:00", "Early Guest");
		booking(ali, "PENDING_PAYMENT", "2027-01-09T11:00:00+08:00", "Paying Guest");
		booking(ali, "COMPLETED", "2027-01-07T11:00:00+08:00", "Done Guest");
		booking(ali, "EXPIRED", "2027-01-10T11:00:00+08:00", "Gone Guest");
		booking(ali, "CONFIRMED", "2027-01-21T19:00:00+08:00", "Last Day Guest");
		booking(ali, "CONFIRMED", "2027-01-22T11:00:00+08:00", "Too Far Guest");
		login("owner@example.com", "secret-password");

		String list = read("/api/admin/bookings").body();

		assertThat(list).contains("\"from\":\"2027-01-07\"", "\"to\":\"2027-01-21\"", "\"truncated\":false",
				"\"customerName\":\"Early Guest\"", "\"barberName\":\"Siva\"", "\"serviceName\":\"Haircut\"",
				"\"phone\":\"012-345 6789\"", "\"email\":\"guest@example.com\"", "\"priceSen\":2500",
				"\"depositSen\":1000", "2027-01-08T11:00:00+08:00")
			.doesNotContain("Gone Guest", "Too Far Guest");
		// A completed booking is not live, so it is not listed by default, even though it is today.
		assertThat(list).doesNotContain("Done Guest");
		assertThat(list.indexOf("Early Guest")).isLessThan(list.indexOf("Late Guest"));
		assertThat(list.indexOf("Late Guest")).isLessThan(list.indexOf("Last Day Guest"));
		assertThat(list.indexOf("Paying Guest")).isGreaterThan(list.indexOf("Early Guest"));
	}

	@Test
	void theListCanBeFiltered() throws Exception {
		booking(siva, "CONFIRMED", "2027-01-08T15:00:00+08:00", "Siva Guest");
		booking(ali, "CONFIRMED", "2027-01-08T11:00:00+08:00", "Ali Guest");
		booking(ali, "COMPLETED", "2027-01-07T11:00:00+08:00", "Done Guest");
		booking(ali, "NO_SHOW", "2027-01-06T11:00:00+08:00", "Absent Guest");
		login("owner@example.com", "secret-password");

		assertThat(read("/api/admin/bookings?barberId=" + siva).body()).contains("Siva Guest")
			.doesNotContain("Ali Guest");
		assertThat(read("/api/admin/bookings?status=COMPLETED&status=NO_SHOW&from=2027-01-01").body())
			.contains("Done Guest", "Absent Guest")
			.doesNotContain("Ali Guest", "Siva Guest");
		assertThat(read("/api/admin/bookings?from=2027-01-08&to=2027-01-08").body()).contains("Siva Guest", "Ali Guest")
			.doesNotContain("Done Guest");
	}

	@Test
	void badFiltersAreRefused() throws Exception {
		login("owner@example.com", "secret-password");

		assertThat(read("/api/admin/bookings?from=2027-01-10&to=2027-01-09").status()).isEqualTo(400);
		assertThat(read("/api/admin/bookings?from=2027-01-01&to=2027-04-30").status()).isEqualTo(400);
		assertThat(read("/api/admin/bookings?from=2027-01-01&to=2027-04-03").status()).isEqualTo(200); // 92 days
		assertThat(read("/api/admin/bookings?status=LOST").status()).isEqualTo(400);
	}

	@Test
	void atMostTwoHundredComeBackAndTheOwnerIsToldThereAreMore() throws Exception {
		jdbc.update("""
				INSERT INTO booking (barber_id, service_id, customer_name, phone, email, starts_at, ends_at, status,
				                     manage_token_hash, price_sen, deposit_sen)
				SELECT ?, 1, 'Guest ' || n, '012-345 6789', 'guest@example.com',
				       timestamptz '2027-01-08 00:00+08' + n * interval '15 minutes',
				       timestamptz '2027-01-08 00:00+08' + n * interval '15 minutes' + interval '15 minutes',
				       'CONFIRMED', gen_random_uuid()::text, 2500, 1000
				FROM generate_series(0, 200) n
				""", ali);
		login("owner@example.com", "secret-password");

		String list = read("/api/admin/bookings?from=2027-01-08&to=2027-01-10").body();

		assertThat(list).contains("\"truncated\":true");
		assertThat(Pattern.compile("\"customerName\"").matcher(list).results().count()).isEqualTo(200);
	}

	@Test
	void aBookingMovesToAnotherTimeWithoutUsingTheCustomersFreeMove() throws Exception {
		long booking = booking(ali, "CONFIRMED", "2027-01-08T11:00:00+08:00");
		String token = tokenFor(booking);
		login("owner@example.com", "secret-password");

		var reply = move(booking, "2027-01-08T15:00:00+08:00", ali);

		assertThat(reply.status()).isEqualTo(200);
		assertThat(reply.body()).contains("\"startsAt\":\"2027-01-08T15:00:00+08:00\"",
				"\"endsAt\":\"2027-01-08T15:30:00+08:00\"", "\"barberName\":\"Ali\"");
		assertThat(startsAt(booking)).isEqualTo(Instant.parse("2027-01-08T07:00:00Z"));
		assertThat(jdbc.queryForObject("SELECT rescheduled_at IS NULL FROM booking WHERE id = ?", Boolean.class,
				booking)).isTrue();
		// The customer's link shows the new time and can still use their own move.
		write("/api/staff/logout", "");
		assertThat(send(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/manage/" + token))
			.body()).contains("2027-01-08T15:00:00+08:00", "\"canReschedule\":true");
	}

	@Test
	void aBookingMovesToAnotherBarber() throws Exception {
		long booking = booking(ali, "CONFIRMED", "2027-01-08T11:00:00+08:00");
		login("owner@example.com", "secret-password");

		var reply = move(booking, "2027-01-08T11:00:00+08:00", siva);

		assertThat(reply.status()).isEqualTo(200);
		assertThat(reply.body()).contains("\"barberName\":\"Siva\"");
		assertThat(jdbc.queryForObject("SELECT barber_id FROM booking WHERE id = ?", Long.class, booking))
			.isEqualTo(siva);
	}

	@Test
	void theOwnerIsNotHeldToTheTwentyFourHourRuleOrTheOneMoveRule() throws Exception {
		long booking = booking(ali, "CONFIRMED", "2027-01-07T17:00:00+08:00"); // three hours away
		jdbc.update("UPDATE booking SET rescheduled_at = now() WHERE id = ?", booking); // the customer already moved it
		login("owner@example.com", "secret-password");

		assertThat(move(booking, "2027-01-07T18:00:00+08:00", ali).status()).isEqualTo(200);
		assertThat(move(booking, "2027-01-09T12:00:00+08:00", siva).status()).isEqualTo(200);
	}

	@Test
	void freeTimesCountTheBookingsOwnTimeAsFree() throws Exception {
		long booking = booking(ali, "CONFIRMED", "2027-01-08T11:00:00+08:00");
		booking(siva, "CONFIRMED", "2027-01-08T12:00:00+08:00");
		login("owner@example.com", "secret-password");

		String alis = read("/api/admin/bookings/" + booking + "/slots?date=2027-01-08&barberId=" + ali).body();
		String sivas = read("/api/admin/bookings/" + booking + "/slots?date=2027-01-08&barberId=" + siva).body();

		assertThat(alis).contains("2027-01-08T11:00:00+08:00", "2027-01-08T11:15:00+08:00");
		assertThat(sivas).contains("2027-01-08T11:00:00+08:00").doesNotContain("2027-01-08T11:45:00+08:00",
				"2027-01-08T12:00:00+08:00");
		assertThat(read("/api/admin/bookings/" + booking + "/slots?date=2027-02-08&barberId=" + ali).status())
			.isEqualTo(400);
		assertThat(read("/api/admin/bookings/999/slots?date=2027-01-08&barberId=" + ali).status()).isEqualTo(404);
	}

	@Test
	void onlyAConfirmedBookingThatHasNotStartedCanMove() throws Exception {
		long pending = booking(ali, "PENDING_PAYMENT", "2027-01-08T11:00:00+08:00");
		long done = booking(ali, "COMPLETED", "2027-01-08T12:00:00+08:00");
		long started = booking(ali, "CONFIRMED", "2027-01-07T13:00:00+08:00");
		login("owner@example.com", "secret-password");

		for (long id : new long[] { pending, done }) {
			var reply = move(id, "2027-01-09T11:00:00+08:00", ali);
			assertThat(reply.status()).isEqualTo(422);
			assertThat(reply.body()).contains("not_confirmed");
		}
		var late = move(started, "2027-01-09T11:00:00+08:00", ali);
		assertThat(late.status()).isEqualTo(422);
		assertThat(late.body()).contains("already_started");
		assertThat(read("/api/admin/bookings/" + pending + "/slots?date=2027-01-09&barberId=" + ali).status())
			.isEqualTo(422);
		assertThat(move(999, "2027-01-09T11:00:00+08:00", ali).status()).isEqualTo(404);
		assertThat(startsAt(pending)).isEqualTo(Instant.parse("2027-01-08T03:00:00Z"));
	}

	@Test
	void timesTheShopDoesNotOfferAreRefusedAndNothingMoves() throws Exception {
		long booking = booking(ali, "CONFIRMED", "2027-01-08T11:00:00+08:00");
		login("owner@example.com", "secret-password");

		for (String when : new String[] { "2027-01-08T21:00:00+08:00", // after closing
				"2027-01-08T11:10:00+08:00", // not on a quarter hour
				"2027-01-07T10:00:00+08:00", // in the past
				"2027-01-22T11:00:00+08:00" }) { // beyond the 14 days
			var reply = move(booking, when, ali);
			assertThat(reply.status()).as(when).isEqualTo(422);
			assertThat(reply.body()).as(when).contains("not_available");
		}
		assertThat(move(booking, "2027-01-09T11:00:00+08:00", 9999).status()).isEqualTo(422);
		assertThat(startsAt(booking)).isEqualTo(Instant.parse("2027-01-08T03:00:00Z"));
	}

	@Test
	void aTakenTimeOrTimeOffIsRefusedAndNothingMoves() throws Exception {
		long booking = booking(ali, "CONFIRMED", "2027-01-08T11:00:00+08:00");
		booking(siva, "CONFIRMED", "2027-01-08T15:00:00+08:00");
		jdbc.update("""
				INSERT INTO time_off (barber_id, starts_at, ends_at, reason)
				VALUES (?, '2027-01-08T17:00:00+08', '2027-01-08T18:00:00+08', 'Dentist')
				""", siva);
		login("owner@example.com", "secret-password");

		var taken = move(booking, "2027-01-08T15:15:00+08:00", siva);
		var off = move(booking, "2027-01-08T17:00:00+08:00", siva);

		assertThat(taken.status()).isEqualTo(409);
		assertThat(taken.body()).contains("slot_taken");
		assertThat(off.status()).isEqualTo(409);
		assertThat(jdbc.queryForObject("SELECT barber_id FROM booking WHERE id = ?", Long.class, booking))
			.isEqualTo(ali);
		assertThat(startsAt(booking)).isEqualTo(Instant.parse("2027-01-08T03:00:00Z"));
	}

	@Test
	void movingToWhereItAlreadyIsChangesNothing() throws Exception {
		long booking = booking(ali, "CONFIRMED", "2027-01-08T11:00:00+08:00");
		login("owner@example.com", "secret-password");

		var reply = move(booking, "2027-01-08T11:00:00+08:00", ali);

		assertThat(reply.status()).isEqualTo(200);
		assertThat(startsAt(booking)).isEqualTo(Instant.parse("2027-01-08T03:00:00Z"));
	}

	private Reply move(long booking, String startsAt, long barber) throws Exception {
		return write("/api/admin/bookings/" + booking + "/move",
				"{\"startsAt\":\"%s\",\"barberId\":%d}".formatted(startsAt, barber));
	}

	private long barber(String email, String name) {
		long staff = jdbc.queryForObject(
				"INSERT INTO staff_user (email, password_hash, role) VALUES (?, ?, 'BARBER') RETURNING id", Long.class,
				email, passwords.encode("secret-password"));
		return jdbc.queryForObject("INSERT INTO barber (staff_user_id, display_name) VALUES (?, ?) RETURNING id",
				Long.class, staff, name);
	}

	private long booking(long barber, String status, String startsAt) {
		return booking(barber, status, startsAt, "Aina binti Rahman");
	}

	/** A 30 minute haircut. Its secret link token is "token-" and the booking's id. */
	private long booking(long barber, String status, String startsAt, String customer) {
		long id = jdbc.queryForObject("""
				INSERT INTO booking (barber_id, service_id, customer_name, phone, email, starts_at, ends_at, status,
				                     manage_token_hash, price_sen, deposit_sen)
				VALUES (?, 1, ?, '012-345 6789', 'guest@example.com', ?::timestamptz,
				        ?::timestamptz + interval '30 minutes', ?, gen_random_uuid()::text, 2500, 1000)
				RETURNING id
				""", Long.class, barber, customer, startsAt, startsAt, status);
		jdbc.update("UPDATE booking SET manage_token_hash = encode(sha256(convert_to(?, 'UTF8')), 'hex') WHERE id = ?",
				"token-" + id, id);
		return id;
	}

	private String tokenFor(long booking) {
		return "token-" + booking;
	}

	private Instant startsAt(long booking) {
		return jdbc.queryForObject("SELECT starts_at FROM booking WHERE id = ?", OffsetDateTime.class, booking)
			.toInstant();
	}

}
