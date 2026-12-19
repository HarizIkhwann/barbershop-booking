package com.barbershop.staff;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.time.Clock;

import static org.mockito.Mockito.when;

import com.barbershop.TestcontainersConfiguration;
import com.barbershop.payment.PaymentGateway;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.convention.TestBean;

/** The owner's barbers: logins, names, turning them off and on, and the weekly hours. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class BarberAdminTest extends CatalogAdminSupport {

	@TestBean(name = "shopClock")
	Clock shopClock;

	static Clock shopClock() {
		return clock();
	}

	/** A payment provider that is set up, so a booking is refused for its own reasons, not for lack of one. */
	@MockitoBean
	PaymentGateway payments;

	@BeforeEach
	void paymentsAreSetUp() {
		when(payments.isConfigured()).thenReturn(true);
	}

	private static String add(String name, String email, String password) {
		return json("displayName", text(name), "email", text(email), "password", text(password));
	}

	private static String edit(String name, String email, boolean active, String newPassword) {
		return newPassword == null ? json("displayName", text(name), "email", text(email), "active", String.valueOf(active))
				: json("displayName", text(name), "email", text(email), "active", String.valueOf(active), "newPassword",
						text(newPassword));
	}

	private static String hours(String... days) {
		return "{\"days\":[" + String.join(",", days) + "]}";
	}

	private static String day(int weekday, String... shifts) {
		StringBuilder out = new StringBuilder("{\"weekday\":" + weekday + ",\"shifts\":[");
		for (int i = 0; i < shifts.length; i += 2) {
			out.append(i > 0 ? "," : "").append("{\"start\":\"").append(shifts[i]).append("\",\"end\":\"")
				.append(shifts[i + 1]).append("\"}");
		}
		return out.append("]}").toString();
	}

	@Test
	void onlyTheOwnerCanUseItAndWritesNeedTheCsrfToken() throws Exception {
		assertThat(read("/api/admin/barbers").status()).isEqualTo(401);

		login("ali@example.com", "secret-password");
		assertThat(read("/api/admin/barbers").status()).isEqualTo(403);
		assertThat(write("/api/admin/barbers", add("Raj", "raj@example.com", "long-enough")).status()).isEqualTo(403);
		assertThat(replace("/api/admin/barbers/" + ali + "/hours", hours()).status()).isEqualTo(403);
		write("/api/staff/logout", "");

		loginAsOwner();
		assertThat(send(post("/api/admin/barbers").contentType("application/json")
			.content(add("Raj", "raj@example.com", "long-enough"))).status()).isEqualTo(403);
		assertThat(send(put("/api/admin/barbers/" + ali + "/hours").contentType("application/json").content(hours()))
			.status()).isEqualTo(403);
		assertThat(count()).isEqualTo(2);
	}

	@Test
	void theListShowsEveryBarberWithTheirWeek() throws Exception {
		loginAsOwner();

		String list = read("/api/admin/barbers").body();

		assertThat(list).contains("\"displayName\":\"Ali\"", "\"email\":\"ali@example.com\"", "\"displayName\":\"Siva\"",
				"{\"start\":\"10:00\",\"end\":\"20:00\"}");
		assertThat(list).doesNotContain("password");
	}

	@Test
	void aNewBarberCanLogInButHasNoHoursYet() throws Exception {
		loginAsOwner();

		var reply = write("/api/admin/barbers", add("  Raj  ", "Raj@Example.com", "long-enough"));

		assertThat(reply.status()).isEqualTo(201);
		assertThat(reply.body()).contains("\"displayName\":\"Raj\"", "\"active\":true", "\"email\":\"Raj@Example.com\"")
			.doesNotContain("long-enough", "password");
		assertThat(jdbc.queryForObject("SELECT role FROM staff_user WHERE email = 'Raj@Example.com'", String.class))
			.isEqualTo("BARBER");
		assertThat(jdbc.queryForObject("SELECT password_hash FROM staff_user WHERE email = 'Raj@Example.com'",
				String.class)).startsWith("$2");
		assertThat(jdbc.queryForObject("SELECT count(*) FROM working_hours w JOIN barber b ON b.id = w.barber_id "
				+ "WHERE b.display_name = 'Raj'", Integer.class)).isZero();
		write("/api/staff/logout", "");
		assertThat(login("raj@example.com", "long-enough").status()).isEqualTo(200);
		assertThat(read("/api/staff/me").body()).contains("\"name\":\"Raj\"");
		assertThat(publicGet("/api/barbers")).contains("Raj");
		assertThat(publicGet("/api/availability?serviceId=1&date=2027-01-08")).doesNotContain("\"Raj\"");
	}

	@Test
	void badBarbersAreRefused() throws Exception {
		loginAsOwner();

		assertThat(write("/api/admin/barbers", add(" ", "a@example.com", "long-enough")).status()).as("blank name").isEqualTo(400);
		assertThat(write("/api/admin/barbers", add("x".repeat(41), "a@example.com", "long-enough")).status()).as("long name").isEqualTo(400);
		assertThat(write("/api/admin/barbers", add("Raj", "not-an-email", "long-enough")).status()).as("email").isEqualTo(400);
		assertThat(write("/api/admin/barbers", add("Raj", "a@example.com", "short")).status()).as("short password").isEqualTo(400);
		assertThat(write("/api/admin/barbers", add("Raj", "a@example.com", "p".repeat(73))).status()).as("long password").isEqualTo(400);
		assertThat(write("/api/admin/barbers", "{}").status()).isEqualTo(400);
		assertThat(count()).isEqualTo(2);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM staff_user", Integer.class)).as("no orphan login").isEqualTo(3);
	}

	@Test
	void anEmailCannotBeUsedTwiceIgnoringCase() throws Exception {
		loginAsOwner();

		var added = write("/api/admin/barbers", add("Raj", "ALI@example.com", "long-enough"));
		var owners = write("/api/admin/barbers", add("Raj", "owner@example.com", "long-enough"));
		var changed = replace("/api/admin/barbers/" + siva, edit("Siva", "Ali@Example.com", true, null).toString());
		var same = replace("/api/admin/barbers/" + siva, edit("Siva", "SIVA@example.com", true, null));

		assertThat(added.status()).isEqualTo(409);
		assertThat(added.body()).isEqualTo("{\"code\":\"email_taken\"}");
		assertThat(owners.status()).isEqualTo(409);
		assertThat(changed.status()).isEqualTo(409);
		assertThat(same.status()).isEqualTo(200);
		assertThat(count()).isEqualTo(2);
	}

	@Test
	void aBarberCanBeRenamedAndGetANewEmailAndPassword() throws Exception {
		loginAsOwner();

		var reply = replace("/api/admin/barbers/" + ali, edit("Ali Hassan", "ali.h@example.com", true, "brand-new-pass"));

		assertThat(reply.status()).isEqualTo(200);
		assertThat(reply.body()).contains("\"displayName\":\"Ali Hassan\"", "\"email\":\"ali.h@example.com\"");
		assertThat(publicGet("/api/barbers")).contains("Ali Hassan");
		write("/api/staff/logout", "");
		assertThat(login("ali@example.com", "secret-password").status()).as("old email").isEqualTo(401);
		assertThat(login("ali.h@example.com", "secret-password").status()).as("old password").isEqualTo(401);
		assertThat(login("ali.h@example.com", "brand-new-pass").status()).isEqualTo(200);
	}

	@Test
	void leavingThePasswordOutKeepsTheOldOne() throws Exception {
		loginAsOwner();

		replace("/api/admin/barbers/" + ali, edit("Ali", "ali@example.com", true, null));
		assertThat(replace("/api/admin/barbers/" + ali, edit("Ali", "ali@example.com", true, "short")).status())
			.as("a bad new password is refused").isEqualTo(400);

		write("/api/staff/logout", "");
		assertThat(login("ali@example.com", "secret-password").status()).isEqualTo(200);
	}

	@Test
	void aBarberTurnedOffIsHiddenCannotLogInAndCanBeTurnedOnAgain() throws Exception {
		loginAsOwner();

		var off = replace("/api/admin/barbers/" + siva, edit("Siva", "siva@example.com", false, null));

		assertThat(off.status()).isEqualTo(200);
		assertThat(publicGet("/api/barbers")).doesNotContain("Siva").contains("Ali");
		assertThat(publicGet("/api/availability?serviceId=1&date=2027-01-08")).doesNotContain("Siva");
		var attempt = send(post("/api/bookings").contentType("application/json").content("""
				{"serviceId":1,"barberId":%d,"startsAt":"2027-01-08T11:00:00+08:00",
				 "name":"Test","phone":"012-111 2222","email":"t@example.com"}
				""".formatted(siva)));
		assertThat(attempt.status()).as(attempt.body()).isEqualTo(404);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM booking", Integer.class)).isZero();
		write("/api/staff/logout", "");
		assertThat(login("siva@example.com", "secret-password").status()).isEqualTo(401);

		loginAsOwner();
		replace("/api/admin/barbers/" + siva, edit("Siva", "siva@example.com", true, null));
		assertThat(publicGet("/api/barbers")).contains("Siva");
		write("/api/staff/logout", "");
		assertThat(login("siva@example.com", "secret-password").status()).isEqualTo(200);
	}

	@Test
	void aBarberWithLiveBookingsCannotBeTurnedOffUntilTheyAreMoved() throws Exception {
		long confirmed = booking(siva, "CONFIRMED", "2027-01-08T11:00:00+08:00");
		jdbc.update("INSERT INTO booking (barber_id, service_id, customer_name, phone, email, starts_at, ends_at, status,"
				+ " hold_expires_at, manage_token_hash, price_sen, deposit_sen) VALUES (?, 1, 'Held', '011', 'h@example.com',"
				+ " '2027-01-08T15:00:00+08'::timestamptz, '2027-01-08T15:30:00+08'::timestamptz, 'PENDING_PAYMENT',"
				+ " '2027-01-07T14:05:00+08'::timestamptz, 'x', 2500, 1000)", siva);
		loginAsOwner();

		var refused = replace("/api/admin/barbers/" + siva, edit("Siva", "siva@example.com", false, null));

		assertThat(refused.status()).isEqualTo(409);
		assertThat(refused.body()).contains("\"code\":\"bookings_inside\"", "\"id\":" + confirmed, "Held");
		assertThat(jdbc.queryForObject("SELECT active FROM barber WHERE id = ?", Boolean.class, siva)).isTrue();

		jdbc.update("UPDATE booking SET barber_id = ?", ali);
		assertThat(replace("/api/admin/barbers/" + siva, edit("Siva", "siva@example.com", false, null)).status())
			.isEqualTo(200);
	}

	@Test
	void pastAndExpiredBookingsDoNotBlockTurningABarberOff() throws Exception {
		booking(siva, "COMPLETED", "2027-01-05T11:00:00+08:00");
		booking(siva, "EXPIRED", "2027-01-08T12:00:00+08:00");
		jdbc.update("INSERT INTO booking (barber_id, service_id, customer_name, phone, email, starts_at, ends_at, status,"
				+ " hold_expires_at, manage_token_hash, price_sen, deposit_sen) VALUES (?, 1, 'Lapsed', '011', 'l@example.com',"
				+ " '2027-01-08T15:00:00+08'::timestamptz, '2027-01-08T15:30:00+08'::timestamptz, 'PENDING_PAYMENT',"
				+ " '2027-01-07T13:00:00+08'::timestamptz, 'y', 2500, 1000)", siva);
		loginAsOwner();

		assertThat(replace("/api/admin/barbers/" + siva, edit("Siva", "siva@example.com", false, null)).status())
			.isEqualTo(200);
	}

	@Test
	void theWeekIsReplacedAndAvailabilityFollowsIt() throws Exception {
		loginAsOwner();

		var reply = replace("/api/admin/barbers/" + ali + "/hours", hours(day(5, "09:00", "12:00", "14:00", "16:00"),
				day(6)));

		assertThat(reply.status()).isEqualTo(200);
		assertThat(reply.body()).contains("{\"weekday\":5,\"shifts\":[{\"start\":\"09:00\",\"end\":\"12:00\"},"
				+ "{\"start\":\"14:00\",\"end\":\"16:00\"}]}", "{\"weekday\":6,\"shifts\":[]}",
				"{\"weekday\":1,\"shifts\":[]}");
		assertThat(jdbc.queryForObject("SELECT count(*) FROM working_hours WHERE barber_id = ?", Integer.class, ali))
			.isEqualTo(2);
		String friday = publicGet("/api/availability?serviceId=1&date=2027-01-08&barberId=" + ali);
		assertThat(friday).contains("2027-01-08T09:00:00+08:00", "2027-01-08T14:00:00+08:00")
			.doesNotContain("2027-01-08T12:00:00+08:00", "2027-01-08T16:00:00+08:00");
		assertThat(jdbc.queryForObject("SELECT count(*) FROM working_hours WHERE barber_id = ?", Integer.class, siva))
			.as("the other barber is untouched").isEqualTo(7);
	}

	@Test
	void badHoursAreRefusedAndTheOldWeekStays() throws Exception {
		loginAsOwner();
		String url = "/api/admin/barbers/" + ali + "/hours";

		assertThat(replace(url, hours(day(1, "10:00", "09:00"))).status()).as("end before start").isEqualTo(400);
		assertThat(replace(url, hours(day(1, "10:00", "10:00"))).status()).as("empty shift").isEqualTo(400);
		assertThat(replace(url, hours(day(1, "09:00", "12:00", "11:00", "14:00"))).status()).as("overlap").isEqualTo(400);
		assertThat(replace(url, hours(day(1, "09:10", "12:00"))).status()).as("not in steps of 15").isEqualTo(400);
		assertThat(replace(url, hours(day(1, "08:00", "09:00", "10:00", "11:00", "12:00", "13:00", "14:00", "15:00")).toString())
			.status()).as("four shifts").isEqualTo(400);
		assertThat(replace(url, hours(day(8, "09:00", "12:00"))).status()).as("no day 8").isEqualTo(400);
		assertThat(replace(url, hours(day(0, "09:00", "12:00"))).status()).as("no day 0").isEqualTo(400);
		assertThat(replace(url, hours(day(1, "09:00", "12:00"), day(1, "13:00", "14:00"))).status()).as("day twice").isEqualTo(400);
		assertThat(replace(url, "{}").status()).isEqualTo(400);
		assertThat(replace("/api/admin/barbers/9999/hours", hours()).status()).isEqualTo(404);

		assertThat(jdbc.queryForObject("SELECT count(*) FROM working_hours WHERE barber_id = ?", Integer.class, ali))
			.isEqualTo(7);
		assertThat(replace(url, hours(day(1, "00:00", "23:45"), day(2, "09:00", "10:00", "10:00", "11:00"))).status())
			.as("touching shifts and the widest day are fine").isEqualTo(200);
	}

	@Test
	void hoursAreRefusedWhileABookingWouldFallOutsideThem() throws Exception {
		long booking = booking(ali, "CONFIRMED", "2027-01-08T11:00:00+08:00");
		loginAsOwner();
		String url = "/api/admin/barbers/" + ali + "/hours";

		var outside = replace(url, hours(day(5, "13:00", "18:00")));
		var straddling = replace(url, hours(day(5, "09:00", "11:15")));
		var dayOff = replace(url, hours(day(5)));

		assertThat(outside.status()).isEqualTo(409);
		assertThat(outside.body()).contains("\"code\":\"bookings_inside\"", "\"id\":" + booking, "Aina binti Rahman");
		assertThat(straddling.status()).isEqualTo(409);
		assertThat(dayOff.status()).isEqualTo(409);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM working_hours WHERE barber_id = ?", Integer.class, ali))
			.as("nothing changed").isEqualTo(7);

		assertThat(replace(url, hours(day(5, "11:00", "11:30"))).status()).as("exactly fits").isEqualTo(200);
		assertThat(replace(url, hours(day(5, "09:00", "10:00", "10:30", "12:00"))).status()).as("fits the second shift")
			.isEqualTo(200);
	}

	@Test
	void anotherBarbersBookingsAndOldBookingsDoNotBlockHours() throws Exception {
		booking(siva, "CONFIRMED", "2027-01-08T11:00:00+08:00");
		booking(ali, "COMPLETED", "2027-01-05T11:00:00+08:00");
		loginAsOwner();

		assertThat(replace("/api/admin/barbers/" + ali + "/hours", hours(day(5, "13:00", "18:00"))).status())
			.isEqualTo(200);
	}

	@Test
	void aBarberCanBeGivenNoHoursAtAll() throws Exception {
		loginAsOwner();

		assertThat(replace("/api/admin/barbers/" + ali + "/hours", hours()).status()).isEqualTo(200);
		assertThat(publicGet("/api/availability?serviceId=1&date=2027-01-08")).doesNotContain("\"" + ali + "\"");
	}

	@Test
	void aBookingCannotBeMovedOutsideTheNewHours() throws Exception {
		long booking = booking(ali, "CONFIRMED", "2027-01-08T11:00:00+08:00");
		loginAsOwner();
		replace("/api/admin/barbers/" + ali + "/hours", hours(day(5, "11:00", "12:00"), day(6, "10:00", "20:00")));

		var inside = write("/api/admin/bookings/" + booking + "/move",
				"{\"startsAt\":\"2027-01-08T11:30:00+08:00\",\"barberId\":" + ali + "}");
		var outside = write("/api/admin/bookings/" + booking + "/move",
				"{\"startsAt\":\"2027-01-08T15:00:00+08:00\",\"barberId\":" + ali + "}");

		assertThat(inside.status()).isEqualTo(200);
		assertThat(outside.status()).isBetween(400, 499);
	}

	private int count() {
		return jdbc.queryForObject("SELECT count(*) FROM barber", Integer.class);
	}

}
