package com.barbershop.staff;

import static org.assertj.core.api.Assertions.assertThat;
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

/** The owner's list of deposits to give back, and recording that it was done in Stripe. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class RefundTest extends StaffSupport {

	@TestBean(name = "shopClock")
	Clock shopClock;

	static Clock shopClock() {
		return clock();
	}

	@Autowired
	PasswordEncoder passwords;

	@BeforeEach
	void shop() {
		long staff = jdbc.queryForObject(
				"INSERT INTO staff_user (email, password_hash, role) VALUES ('ali@example.com', ?, 'BARBER') RETURNING id",
				Long.class, passwords.encode("secret-password"));
		jdbc.update("INSERT INTO barber (staff_user_id, display_name) VALUES (?, 'Ali')", staff);
		jdbc.update("INSERT INTO service (name, duration_min, price_sen) VALUES ('Haircut', 30, 2500)");
		jdbc.update("INSERT INTO staff_user (email, password_hash, role) VALUES ('owner@example.com', ?, 'ADMIN')",
				passwords.encode("secret-password"));
	}

	@Test
	void onlyTheOwnerCanUseItAndRecordingNeedsTheCsrfToken() throws Exception {
		long payment = payment("REFUND_DUE", "Aina binti Rahman", "2027-01-06T10:00:00+08:00");
		assertThat(read("/api/admin/refunds").status()).isEqualTo(401);

		login("ali@example.com", "secret-password");
		assertThat(read("/api/admin/refunds").status()).isEqualTo(403);
		assertThat(write("/api/admin/refunds/" + payment + "/record", "{}").status()).isEqualTo(403);
		write("/api/staff/logout", "");

		login("owner@example.com", "secret-password");
		assertThat(send(post("/api/admin/refunds/" + payment + "/record").contentType("application/json").content("{}"))
			.status()).isEqualTo(403);
		assertThat(status(payment)).isEqualTo("REFUND_DUE");
	}

	@Test
	void theDueListHasWhatTheOwnerNeedsToFindItInStripe() throws Exception {
		long older = payment("REFUND_DUE", "Older Guest", "2027-01-05T10:00:00+08:00");
		jdbc.update("UPDATE payment SET paid_at = '2027-01-05T09:00+08' WHERE id = ?", older);
		payment("REFUND_DUE", "Newer Guest", "2027-01-06T10:00:00+08:00");
		payment("PAID", "Paid Guest", "2027-01-08T10:00:00+08:00");
		payment("PENDING", "Pending Guest", "2027-01-08T11:00:00+08:00");
		login("owner@example.com", "secret-password");

		String list = read("/api/admin/refunds").body();

		assertThat(list).contains("\"due\":2", "\"customerName\":\"Newer Guest\"", "\"sessionId\":\"cs_test_",
				"\"amountSen\":1000", "\"phone\":\"012-345 6789\"", "\"email\":\"guest@example.com\"",
				"\"serviceName\":\"Haircut\"", "\"barberName\":\"Ali\"", "\"startsAt\":\"2027-01-06T10:00:00+08:00\"",
				"\"status\":\"REFUND_DUE\"")
			.doesNotContain("Paid Guest", "Pending Guest");
		assertThat(list.indexOf("Newer Guest")).isLessThan(list.indexOf("Older Guest"));
		assertThat(read("/api/admin/refunds?status=done").body()).contains("\"refunds\":[]", "\"due\":2");
		assertThat(read("/api/admin/refunds?status=all").status()).isEqualTo(400);
	}

	@Test
	void recordingARefundStoresWhoWhenAndTheNote() throws Exception {
		long payment = payment("REFUND_DUE", "Aina binti Rahman", "2027-01-06T10:00:00+08:00");
		login("owner@example.com", "secret-password");

		var reply = write("/api/admin/refunds/" + payment + "/record", "{\"note\":\"  re_1ABC  \"}");

		assertThat(reply.status()).isEqualTo(200);
		assertThat(reply.body()).contains("\"status\":\"REFUNDED\"", "\"refundedBy\":\"owner@example.com\"",
				"\"note\":\"re_1ABC\"", "\"refundedAt\":\"2027-01-07T14:00:00+08:00\"");
		assertThat(status(payment)).isEqualTo("REFUNDED");
		assertThat(jdbc.queryForObject("SELECT refunded_at FROM payment", OffsetDateTime.class).toInstant())
			.isEqualTo(Instant.parse("2027-01-07T06:00:00Z"));
		assertThat(read("/api/admin/refunds").body()).contains("\"due\":0", "\"refunds\":[]");
		assertThat(read("/api/admin/refunds?status=done").body()).contains("Aina binti Rahman", "re_1ABC");
	}

	@Test
	void aNoteIsOptional() throws Exception {
		long payment = payment("REFUND_DUE", "Aina binti Rahman", "2027-01-06T10:00:00+08:00");
		long other = payment("REFUND_DUE", "Other Guest", "2027-01-06T12:00:00+08:00");
		login("owner@example.com", "secret-password");

		assertThat(write("/api/admin/refunds/" + payment + "/record", "").status()).isEqualTo(200);
		assertThat(write("/api/admin/refunds/" + other + "/record", "{}").body()).contains("\"note\":null");
	}

	@Test
	void recordingItAgainChangesNothing() throws Exception {
		long payment = payment("REFUND_DUE", "Aina binti Rahman", "2027-01-06T10:00:00+08:00");
		login("owner@example.com", "secret-password");
		write("/api/admin/refunds/" + payment + "/record", "{\"note\":\"first\"}");
		NOW.set(Instant.parse("2027-01-07T08:00:00Z"));

		var again = write("/api/admin/refunds/" + payment + "/record", "{\"note\":\"second\"}");

		assertThat(again.status()).isEqualTo(200);
		assertThat(again.body()).contains("\"note\":\"first\"", "\"refundedAt\":\"2027-01-07T14:00:00+08:00\"");
	}

	@Test
	void onlyAPaymentThatIsDueCanBeRecorded() throws Exception {
		long paid = payment("PAID", "Paid Guest", "2027-01-08T10:00:00+08:00");
		long expired = payment("EXPIRED", "Gone Guest", "2027-01-08T11:00:00+08:00");
		long due = payment("REFUND_DUE", "Due Guest", "2027-01-08T12:00:00+08:00");
		login("owner@example.com", "secret-password");

		for (long id : new long[] { paid, expired }) {
			var reply = write("/api/admin/refunds/" + id + "/record", "{}");
			assertThat(reply.status()).isEqualTo(422);
			assertThat(reply.body()).isEqualTo("{\"code\":\"not_due\"}");
		}
		assertThat(write("/api/admin/refunds/9999/record", "{}").status()).isEqualTo(404);
		assertThat(write("/api/admin/refunds/" + due + "/record", "{\"note\":\"" + "x".repeat(201) + "\"}").status())
			.isEqualTo(400);
		assertThat(status(paid)).isEqualTo("PAID");
		assertThat(status(due)).isEqualTo("REFUND_DUE");
	}

	@Test
	void nothingIsMadeUpOutsideTheDemo() throws Exception {
		login("owner@example.com", "secret-password");

		assertThat(read("/api/admin/refunds").body()).isEqualTo("{\"due\":0,\"refunds\":[]}");
		assertThat(jdbc.queryForObject("SELECT count(*) FROM payment", Integer.class)).isZero();
	}

	private long payment(String status, String customer, String startsAt) {
		long booking = jdbc.queryForObject("""
				INSERT INTO booking (barber_id, service_id, customer_name, phone, email, starts_at, ends_at, status,
				                     manage_token_hash, price_sen, deposit_sen)
				VALUES (1, 1, ?, '012-345 6789', 'guest@example.com', ?::timestamptz,
				        ?::timestamptz + interval '30 minutes', 'EXPIRED', gen_random_uuid()::text, 2500, 1000)
				RETURNING id
				""", Long.class, customer, startsAt, startsAt);
		return jdbc.queryForObject("""
				INSERT INTO payment (booking_id, stripe_session_id, amount_sen, status, paid_at)
				VALUES (?, 'cs_test_' || gen_random_uuid()::text, 1000, ?, '2027-01-06T12:00+08') RETURNING id
				""", Long.class, booking, status);
	}

	private String status(long payment) {
		return jdbc.queryForObject("SELECT status FROM payment WHERE id = ?", String.class, payment);
	}

}
