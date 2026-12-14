package com.barbershop.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import com.barbershop.TestcontainersConfiguration;
import com.barbershop.email.EmailSender;
import com.barbershop.payment.PaymentGateway;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** Commits for real, so races and after-commit emails behave as they do live. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = "stripe.webhook-secret=" + BookingFlowTest.SECRET)
@AutoConfigureMockMvc
class BookingFlowTest {

	static final String SECRET = "whsec_test_only";

	/** 09:00 on Monday 4 January 2027 in the shop. */
	@TestBean(name = "shopClock")
	Clock clock;

	static Clock clock() {
		return Clock.fixed(Instant.parse("2027-01-04T01:00:00Z"), ZoneId.of("Asia/Kuala_Lumpur"));
	}

	@MockitoBean
	PaymentGateway payments;

	@MockitoBean
	EmailSender email;

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	ExpiryJob expiryJob;

	final AtomicInteger sessions = new AtomicInteger();

	long ali;

	long service;

	@BeforeEach
	void shop() {
		empty();
		when(payments.isConfigured()).thenReturn(true);
		when(payments.createCheckout(any())).thenAnswer(call -> {
			String id = "cs_" + sessions.incrementAndGet();
			return new PaymentGateway.CheckoutPage(id, "https://checkout.example/" + id);
		});
		ali = barber("Ali");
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
	void holdsTheSlotAndReturnsThePaymentPage() throws Exception {
		var response = book(ali, "10:00");

		assertThat(response.status()).isEqualTo(201);
		assertThat(response.body()).contains("https://checkout.example/cs_1");
		assertThat(statuses()).containsExactly("PENDING_PAYMENT");
		assertThat(one("SELECT extract(epoch FROM hold_expires_at)::bigint FROM booking", Long.class))
				.isEqualTo(Instant.parse("2027-01-04T01:10:00Z").getEpochSecond());
		assertThat(one("SELECT amount_sen FROM payment", Integer.class)).isEqualTo(1000);
	}

	@Test
	void refusesADoubleBooking() throws Exception {
		book(ali, "10:00");

		assertThat(book(ali, "10:00").status()).isEqualTo(409);
		assertThat(book(ali, "10:15").status()).isEqualTo(409);
		assertThat(statuses()).hasSize(1);
	}

	@Test
	void twoPeopleAtTheSameMomentGetOneBooking() {
		var results = IntStream.range(0, 2).parallel().mapToObj(i -> {
			try {
				return book(ali, "10:00").status();
			}
			catch (Exception ex) {
				throw new IllegalStateException(ex);
			}
		}).toList();

		assertThat(results).containsExactlyInAnyOrder(201, 409);
	}

	@Test
	void anyoneFreeMovesOnToTheNextBarber() throws Exception {
		long siva = barber("Siva");

		assertThat(book(null, "10:00").status()).isEqualTo(201);
		assertThat(book(null, "10:00").status()).isEqualTo(201);
		assertThat(book(null, "10:00").status()).isEqualTo(409);
		assertThat(jdbc.queryForList("SELECT barber_id FROM booking ORDER BY id", Long.class))
				.containsExactly(ali, siva);
	}

	@Test
	void aHoldThatRanOutDoesNotBlock() throws Exception {
		book(ali, "10:00");
		runOutTheHolds();

		assertThat(book(ali, "10:00").status()).isEqualTo(201);
		assertThat(statuses()).containsExactly("EXPIRED", "PENDING_PAYMENT");
	}

	@Test
	void refusesBadInputAndTimesNotOnOffer() throws Exception {
		assertThat(book(ali, "10:05").status()).isEqualTo(409);
		assertThat(send("""
				{"serviceId":%d,"startsAt":"2027-01-04T10:00:00+08:00","name":"","phone":"x","email":"no"}
				""".formatted(service)).status()).isEqualTo(400);
		assertThat(statuses()).isEmpty();
	}

	@Test
	void savesNothingWhenPaymentIsNotSetUp() throws Exception {
		when(payments.isConfigured()).thenReturn(false);

		assertThat(book(ali, "10:00").status()).isEqualTo(503);
		assertThat(statuses()).isEmpty();
	}

	@Test
	void freesTheSlotWhenTheProviderFails() throws Exception {
		when(payments.createCheckout(any())).thenThrow(new IllegalStateException("down"));

		assertThat(book(ali, "10:00").status()).isEqualTo(502);
		assertThat(statuses()).containsExactly("EXPIRED");
	}

	@Test
	void verifiedPaymentConfirmsOnceAndEmailsASecretLink() throws Exception {
		book(ali, "10:00");

		assertThat(webhook(paid("evt_1", "cs_1"), SECRET)).isEqualTo(200);
		assertThat(webhook(paid("evt_1", "cs_1"), SECRET)).isEqualTo(200);

		assertThat(statuses()).containsExactly("CONFIRMED");
		assertThat(one("SELECT status FROM payment", String.class)).isEqualTo("PAID");
		var body = ArgumentCaptor.forClass(String.class);
		verify(email).send(eq("a@example.com"), anyString(), body.capture());
		assertThat(body.getValue()).contains("Haircut with Ali", "10:00 AM");
		String token = body.getValue().replaceAll("(?s).*/manage/([A-Za-z0-9_-]+).*", "$1");
		String summary = mvc.perform(get("/api/manage/" + token)).andReturn().getResponse().getContentAsString();
		assertThat(summary).contains("\"status\":\"CONFIRMED\"", "2027-01-04T10:00:00+08:00")
				.doesNotContain("a@example.com");
		assertThat(mvc.perform(get("/api/bookings/status?sessionId=cs_1")).andReturn().getResponse().getStatus())
				.isEqualTo(200);
	}

	@Test
	void ignoresAWebhookWithABadSignature() throws Exception {
		book(ali, "10:00");

		assertThat(webhook(paid("evt_1", "cs_1"), "whsec_wrong")).isEqualTo(400);
		assertThat(statuses()).containsExactly("PENDING_PAYMENT");
		verify(email, never()).send(anyString(), anyString(), anyString());
	}

	@Test
	void acceptsAndIgnoresAPaymentItDoesNotKnow() throws Exception {
		book(ali, "10:00");

		assertThat(webhook(paid("evt_1", "cs_unknown"), SECRET)).isEqualTo(200);
		assertThat(statuses()).containsExactly("PENDING_PAYMENT");
	}

	@Test
	void refusesAPaymentOfTheWrongAmount() throws Exception {
		book(ali, "10:00");

		assertThat(webhook(paid("evt_1", "cs_1", 100), SECRET)).isEqualTo(400);
		assertThat(statuses()).containsExactly("PENDING_PAYMENT");
		assertThat(one("SELECT count(*) FROM webhook_event", Integer.class)).isZero();
	}

	@Test
	void olderExpiryEventCannotUndoAPayment() throws Exception {
		book(ali, "10:00");
		webhook(paid("evt_2", "cs_1"), SECRET);

		assertThat(webhook("""
				{"id":"evt_1","type":"checkout.session.expired","data":{"object":{"id":"cs_1"}}}""", SECRET))
				.isEqualTo(200);
		assertThat(statuses()).containsExactly("CONFIRMED");
		assertThat(one("SELECT status FROM payment", String.class)).isEqualTo("PAID");
	}

	@Test
	void latePaymentStillCountsWhenTheSlotIsFree() throws Exception {
		book(ali, "10:00");
		runOutTheHolds();
		expiryJob.run();

		webhook(paid("evt_1", "cs_1"), SECRET);

		assertThat(statuses()).containsExactly("CONFIRMED");
	}

	@Test
	void latePaymentForATakenSlotIsFlaggedForRefund() throws Exception {
		book(ali, "10:00");
		runOutTheHolds();
		book(ali, "10:00");

		webhook(paid("evt_1", "cs_1"), SECRET);

		assertThat(statuses()).containsExactly("EXPIRED", "PENDING_PAYMENT");
		assertThat(one("SELECT status FROM payment WHERE stripe_session_id = 'cs_1'", String.class))
				.isEqualTo("REFUND_DUE");
		verify(email, never()).send(anyString(), anyString(), anyString());
	}

	@Test
	void expiryJobEndsStaleHoldsAndTheirPaymentPages() throws Exception {
		book(ali, "10:00");
		runOutTheHolds();

		expiryJob.run();

		assertThat(statuses()).containsExactly("EXPIRED");
		verify(payments).expire("cs_1");
		assertThat(one("SELECT status FROM payment", String.class)).isEqualTo("EXPIRED");
	}

	private record Response(int status, String body) {
	}

	private Response book(Long barberId, String time) throws Exception {
		return send("""
				{"serviceId":%d,"barberId":%s,"startsAt":"2027-01-04T%s:00+08:00",
				 "name":"Test","phone":"012-345 6789","email":"a@example.com"}
				""".formatted(service, barberId, time));
	}

	private Response send(String json) throws Exception {
		var response = mvc.perform(post("/api/bookings").contentType(MediaType.APPLICATION_JSON).content(json))
				.andReturn()
				.getResponse();
		return new Response(response.getStatus(), response.getContentAsString());
	}

	private int webhook(String payload, String secret) throws Exception {
		long now = Instant.now().getEpochSecond();
		var mac = Mac.getInstance("HmacSHA256");
		mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
		String signature = HexFormat.of()
				.formatHex(mac.doFinal((now + "." + payload).getBytes(StandardCharsets.UTF_8)));
		return mvc
				.perform(post("/api/payments/stripe/webhook").contentType(MediaType.APPLICATION_JSON)
						.header("Stripe-Signature", "t=" + now + ",v1=" + signature)
						.content(payload))
				.andReturn()
				.getResponse()
				.getStatus();
	}

	/** In these tests session cs_1 belongs to booking 1, and so on. */
	private static String paid(String eventId, String sessionId) {
		return paid(eventId, sessionId, 1000);
	}

	private static String paid(String eventId, String sessionId, int amount) {
		return """
				{"id":"%s","type":"checkout.session.completed",
				 "data":{"object":{"id":"%s","payment_status":"paid","currency":"myr","amount_total":%d,
				                   "client_reference_id":"%s"}}}"""
				.formatted(eventId, sessionId, amount, sessionId.substring(3));
	}

	private void runOutTheHolds() {
		jdbc.update("UPDATE booking SET hold_expires_at = '2027-01-04T00:59:00Z' WHERE status = 'PENDING_PAYMENT'");
	}

	private List<String> statuses() {
		return jdbc.queryForList("SELECT status FROM booking ORDER BY id", String.class);
	}

	private <T> T one(String sql, Class<T> type) {
		return jdbc.queryForObject(sql, type);
	}

	private long barber(String name) {
		long staff = jdbc.queryForObject(
				"INSERT INTO staff_user (email, password_hash, role) VALUES (?, 'x', 'BARBER') RETURNING id",
				Long.class, name + "@example.com");
		long id = jdbc.queryForObject("INSERT INTO barber (staff_user_id, display_name) VALUES (?, ?) RETURNING id",
				Long.class, staff, name);
		jdbc.update("INSERT INTO working_hours (barber_id, weekday, start_time, end_time) VALUES (?, 1, '10:00', '12:00')",
				id);
		return id;
	}

}
