package com.barbershop.staff;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;

import com.barbershop.TestcontainersConfiguration;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.convention.TestBean;

/** The owner's time off: adding, removing, the clash rule, and that the rest of the shop respects it. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class TimeOffTest extends StaffSupport {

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
		jdbc.update("""
				INSERT INTO working_hours (barber_id, weekday, start_time, end_time)
				SELECT b.id, d, TIME '10:00', TIME '20:00' FROM barber b CROSS JOIN generate_series(1, 7) d
				""");
		jdbc.update("INSERT INTO staff_user (email, password_hash, role) VALUES ('owner@example.com', ?, 'ADMIN')",
				passwords.encode("secret-password"));
	}

	@Test
	void onlyTheOwnerCanUseItAndWritesNeedTheCsrfToken() throws Exception {
		assertThat(read("/api/admin/time-off").status()).isEqualTo(401);

		login("ali@example.com", "secret-password");
		assertThat(read("/api/admin/time-off").status()).isEqualTo(403);
		assertThat(add(ali, "2027-01-08", "2027-01-08", null, null).status()).isEqualTo(403);
		write("/api/staff/logout", "");

		login("owner@example.com", "secret-password");
		assertThat(send(post("/api/admin/time-off").contentType("application/json")
			.content(body(ali, "2027-01-08", "2027-01-08", null, null))).status()).isEqualTo(403);
		long id = id(add(ali, "2027-01-08", "2027-01-08", null, null));
		assertThat(send(delete("/api/admin/time-off/" + id)).status()).isEqualTo(403);
		assertThat(count()).isEqualTo(1);
	}

	@Test
	void wholeDaysRunFromShopMidnightToShopMidnight() throws Exception {
		login("owner@example.com", "secret-password");

		var reply = add(ali, "2027-01-08", "2027-01-09", null, null, "Holiday");

		assertThat(reply.status()).isEqualTo(201);
		assertThat(reply.body()).contains("\"startsAt\":\"2027-01-08T00:00:00+08:00\"",
				"\"endsAt\":\"2027-01-10T00:00:00+08:00\"", "\"allDay\":true", "\"reason\":\"Holiday\"",
				"\"barberName\":\"Ali\"");
		assertThat(jdbc.queryForObject("SELECT starts_at FROM time_off", OffsetDateTime.class).toInstant())
			.isEqualTo(Instant.parse("2027-01-07T16:00:00Z"));
	}

	@Test
	void hoursOnOneDayAreNotAllDay() throws Exception {
		login("owner@example.com", "secret-password");

		var reply = add(ali, "2027-01-08", "2027-01-08", "14:00", "17:00");

		assertThat(reply.status()).isEqualTo(201);
		assertThat(reply.body()).contains("\"startsAt\":\"2027-01-08T14:00:00+08:00\"",
				"\"endsAt\":\"2027-01-08T17:00:00+08:00\"", "\"allDay\":false", "\"reason\":null");
	}

	@Test
	void theListShowsOnlyUpcomingTimeOffEarliestFirstAndCanBeFiltered() throws Exception {
		jdbc.update("INSERT INTO time_off (barber_id, starts_at, ends_at) VALUES (?, '2027-01-05T00:00+08', '2027-01-06T00:00+08')", ali);
		jdbc.update("INSERT INTO time_off (barber_id, starts_at, ends_at, reason) VALUES (?, '2027-01-12T00:00+08', '2027-01-13T00:00+08', 'Later')", siva);
		jdbc.update("INSERT INTO time_off (barber_id, starts_at, ends_at, reason) VALUES (?, '2027-01-09T00:00+08', '2027-01-10T00:00+08', 'Sooner')", ali);
		jdbc.update("INSERT INTO time_off (barber_id, starts_at, ends_at, reason) VALUES (?, '2027-01-07T10:00+08', '2027-01-07T16:00+08', 'Under way')", ali);
		login("owner@example.com", "secret-password");

		String all = read("/api/admin/time-off").body();

		assertThat(all).contains("Under way", "Sooner", "Later").doesNotContain("2027-01-05");
		assertThat(all.indexOf("Under way")).isLessThan(all.indexOf("Sooner"));
		assertThat(all.indexOf("Sooner")).isLessThan(all.indexOf("Later"));
		assertThat(read("/api/admin/time-off?barberId=" + siva).body()).contains("Later").doesNotContain("Sooner");
	}

	@Test
	void removingTimeOffBringsTheTimesBackAndIsFinal() throws Exception {
		login("owner@example.com", "secret-password");
		long id = id(add(ali, "2027-01-08", "2027-01-08", "14:00", "17:00"));
		String during = freeTimes(ali, "2027-01-08");
		assertThat(during).contains("2027-01-08T13:30:00+08:00", "2027-01-08T17:00:00+08:00")
			.doesNotContain("2027-01-08T14:00:00+08:00", "2027-01-08T16:30:00+08:00");

		assertThat(remove("/api/admin/time-off/" + id).status()).isEqualTo(204);

		assertThat(freeTimes(ali, "2027-01-08")).contains("2027-01-08T14:00:00+08:00", "2027-01-08T16:30:00+08:00");
		assertThat(remove("/api/admin/time-off/" + id).status()).isEqualTo(404);
		assertThat(remove("/api/admin/time-off/999").status()).isEqualTo(404);
	}

	@Test
	void timeThatHasEndedCannotBeRemoved() throws Exception {
		jdbc.update("INSERT INTO time_off (barber_id, starts_at, ends_at) VALUES (?, '2027-01-05T00:00+08', '2027-01-06T00:00+08')", ali);
		login("owner@example.com", "secret-password");

		assertThat(remove("/api/admin/time-off/1").status()).isEqualTo(404);
		assertThat(count()).isEqualTo(1);
	}

	@Test
	void timeOffAlsoStopsMovesAndTheCustomersOwnChange() throws Exception {
		long booking = booking(siva, "CONFIRMED", "2027-01-09T11:00:00+08:00");
		login("owner@example.com", "secret-password");
		add(ali, "2027-01-09", "2027-01-09", "14:00", "17:00");

		var ownerMove = write("/api/admin/bookings/" + booking + "/move",
				"{\"startsAt\":\"2027-01-09T14:30:00+08:00\",\"barberId\":" + ali + "}");
		var ownerSlots = read("/api/admin/bookings/" + booking + "/slots?date=2027-01-09&barberId=" + ali).body();
		String customerSlots = mvc.perform(get("/api/manage/token-" + booking + "/slots?date=2027-01-09"))
			.andReturn()
			.getResponse()
			.getContentAsString();

		assertThat(ownerMove.status()).isEqualTo(409);
		assertThat(ownerSlots).contains("2027-01-09T13:30:00+08:00").doesNotContain("2027-01-09T14:30:00+08:00");
		assertThat(customerSlots).contains("2027-01-09T11:15:00+08:00");
		jdbc.update("UPDATE booking SET barber_id = ? WHERE id = ?", ali, booking);
		String aliCustomer = mvc.perform(get("/api/manage/token-" + booking + "/slots?date=2027-01-09"))
			.andReturn()
			.getResponse()
			.getContentAsString();
		assertThat(aliCustomer).contains("2027-01-09T13:30:00+08:00").doesNotContain("2027-01-09T14:00:00+08:00");
	}

	@Test
	void badTimeOffIsRefusedAndNothingIsSaved() throws Exception {
		login("owner@example.com", "secret-password");

		assertThat(add(9999, "2027-01-08", "2027-01-08", null, null).status()).as("no such barber").isEqualTo(400);
		assertThat(add(ali, "2027-01-09", "2027-01-08", null, null).status()).as("last day before first").isEqualTo(400);
		assertThat(add(ali, "2027-01-08", "2027-01-09", "10:00", "12:00").status()).as("hours over two days").isEqualTo(400);
		assertThat(add(ali, "2027-01-08", "2027-01-08", "12:00", "12:00").status()).as("empty hours").isEqualTo(400);
		assertThat(add(ali, "2027-01-08", "2027-01-08", "14:00", "12:00").status()).as("backwards hours").isEqualTo(400);
		assertThat(add(ali, "2027-01-08", "2027-01-08", "10:00", null).status()).as("one time only").isEqualTo(400);
		assertThat(add(ali, "2027-01-01", "2027-01-06", null, null).status()).as("already over").isEqualTo(400);
		assertThat(add(ali, "2027-01-08", "2027-04-15", null, null).status()).as("over 92 days").isEqualTo(400);
		assertThat(add(ali, "2027-01-08", "2027-01-08", null, null, "x".repeat(201)).status()).as("long reason")
			.isEqualTo(400);
		assertThat(write("/api/admin/time-off", "{}").status()).as("nothing given").isEqualTo(400);
		assertThat(count()).isZero();

		assertThat(add(ali, "2027-01-08", "2027-04-09", null, null).status()).as("exactly 92 days").isEqualTo(201);
	}

	@Test
	void timeOffStartedEarlierTodayIsAllowedWhileItIsStillRunning() throws Exception {
		login("owner@example.com", "secret-password");

		assertThat(add(ali, "2027-01-07", "2027-01-07", null, null, "Unwell").status()).isEqualTo(201);
	}

	@Test
	void timeOffThatOverlapsExistingTimeOffForTheSameBarberIsRefused() throws Exception {
		login("owner@example.com", "secret-password");
		add(ali, "2027-01-08", "2027-01-10", null, null);

		var overlapping = add(ali, "2027-01-10", "2027-01-12", null, null);
		var touching = add(ali, "2027-01-11", "2027-01-12", null, null);
		var otherBarber = add(siva, "2027-01-08", "2027-01-10", null, null);

		assertThat(overlapping.status()).isEqualTo(409);
		assertThat(overlapping.body()).isEqualTo("{\"code\":\"time_off_overlaps\"}");
		assertThat(touching.status()).as("starts where the other ends").isEqualTo(201);
		assertThat(otherBarber.status()).isEqualTo(201);
	}

	@Test
	void confirmedBookingsInsideAreListedAndNothingIsSaved() throws Exception {
		booking(ali, "CONFIRMED", "2027-01-08T11:00:00+08:00", "Early Guest");
		booking(ali, "CONFIRMED", "2027-01-08T15:00:00+08:00", "Afternoon Guest");
		booking(ali, "CONFIRMED", "2027-01-09T11:00:00+08:00", "Next Day Guest");
		booking(siva, "CONFIRMED", "2027-01-08T11:00:00+08:00", "Siva Guest");
		login("owner@example.com", "secret-password");

		var reply = add(ali, "2027-01-08", "2027-01-08", null, null);

		assertThat(reply.status()).isEqualTo(409);
		assertThat(reply.body()).contains("\"code\":\"bookings_inside\"", "Early Guest", "Afternoon Guest",
				"\"serviceName\":\"Haircut\"", "2027-01-08T11:00:00+08:00")
			.doesNotContain("Next Day Guest", "Siva Guest");
		assertThat(reply.body().indexOf("Early Guest")).isLessThan(reply.body().indexOf("Afternoon Guest"));
		assertThat(count()).isZero();
	}

	@Test
	void aBookingJustOutsideTheHoursDoesNotClash() throws Exception {
		booking(ali, "CONFIRMED", "2027-01-08T11:00:00+08:00"); // 11:00 to 11:30
		login("owner@example.com", "secret-password");

		assertThat(add(ali, "2027-01-08", "2027-01-08", "11:30", "13:00").status()).as("ends as it starts").isEqualTo(201);
		assertThat(add(ali, "2027-01-08", "2027-01-08", "10:00", "11:00").status()).as("starts as it ends").isEqualTo(201);
	}

	@Test
	void onlyLiveBookingsClash() throws Exception {
		booking(ali, "COMPLETED", "2027-01-07T10:00:00+08:00");
		booking(ali, "NO_SHOW", "2027-01-07T10:30:00+08:00");
		booking(ali, "EXPIRED", "2027-01-07T15:00:00+08:00");
		long ranOut = booking(ali, "PENDING_PAYMENT", "2027-01-07T16:00:00+08:00");
		jdbc.update("UPDATE booking SET hold_expires_at = '2027-01-07T13:00+08' WHERE id = ?", ranOut);
		login("owner@example.com", "secret-password");

		assertThat(add(ali, "2027-01-07", "2027-01-07", "10:00", "18:00").status()).isEqualTo(201);
	}

	@Test
	void anUnpaidHoldThatHasNotRunOutAndAnUnclosedStartedBookingBothClash() throws Exception {
		long hold = booking(ali, "PENDING_PAYMENT", "2027-01-08T11:00:00+08:00");
		jdbc.update("UPDATE booking SET hold_expires_at = '2027-01-07T14:05+08' WHERE id = ?", hold);
		booking(siva, "CONFIRMED", "2027-01-07T13:30:00+08:00"); // started at 13:30, now 14:00, not closed
		login("owner@example.com", "secret-password");

		assertThat(add(ali, "2027-01-08", "2027-01-08", null, null).body()).contains("PENDING_PAYMENT");
		assertThat(add(siva, "2027-01-07", "2027-01-07", "13:45", "18:00").status()).isEqualTo(409);
		assertThat(count()).isZero();
	}

	@Test
	void anyMoreThanAHundredUpcomingEntriesAreRefused() throws Exception {
		jdbc.update("""
				INSERT INTO time_off (barber_id, starts_at, ends_at)
				SELECT ?, timestamptz '2027-02-01 00:00+08' + n * interval '1 day',
				       timestamptz '2027-02-01 00:00+08' + n * interval '1 day' + interval '1 hour'
				FROM generate_series(0, 99) n
				""", siva);
		login("owner@example.com", "secret-password");

		var reply = add(ali, "2027-01-08", "2027-01-08", null, null);

		assertThat(reply.status()).isEqualTo(409);
		assertThat(reply.body()).isEqualTo("{\"code\":\"too_many\"}");
	}

	private String freeTimes(long barber, String date) throws Exception {
		return mvc.perform(get("/api/availability?serviceId=1&date=" + date + "&barberId=" + barber))
			.andReturn()
			.getResponse()
			.getContentAsString();
	}

	private Reply add(long barber, String from, String to, String start, String end) throws Exception {
		return add(barber, from, to, start, end, null);
	}

	private Reply add(long barber, String from, String to, String start, String end, String reason) throws Exception {
		return write("/api/admin/time-off", body(barber, from, to, start, end, reason));
	}

	private static String body(long barber, String from, String to, String start, String end) {
		return body(barber, from, to, start, end, null);
	}

	private static String body(long barber, String from, String to, String start, String end, String reason) {
		return "{\"barberId\":%d,\"fromDate\":\"%s\",\"toDate\":\"%s\"%s%s%s}".formatted(barber, from, to,
				start == null ? "" : ",\"startTime\":\"" + start + "\"", end == null ? "" : ",\"endTime\":\"" + end + "\"",
				reason == null ? "" : ",\"reason\":\"" + reason + "\"");
	}

	private long id(Reply reply) {
		return Long.parseLong(reply.body().replaceAll("^\\{\"id\":(\\d+).*$", "$1"));
	}

	private int count() {
		return jdbc.queryForObject("SELECT count(*) FROM time_off", Integer.class);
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

}
