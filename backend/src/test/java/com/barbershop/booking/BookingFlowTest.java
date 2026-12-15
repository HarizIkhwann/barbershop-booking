package com.barbershop.booking;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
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
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import com.barbershop.ratelimit.RateLimiter;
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

	@Autowired
	RateLimiter limiter;

	final AtomicInteger sessions = new AtomicInteger();

	final AtomicInteger customers = new AtomicInteger();

	long ali;

	long service;

	@BeforeEach
	void shop() {
		empty();
		limiter.reset();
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
		book(ali, "10:00", "a@example.com", "012-345 6789");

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

	@Test
	void refusesAThirdUnpaidHoldForTheSameEmailOrPhone() throws Exception {
		book(ali, "10:00", "a@example.com", "012-345 6789");
		book(ali, "10:30", "a@example.com", "012-345 6789");

		var sameEmail = book(ali, "11:00", "A@Example.com", "019 111 2222");
		assertThat(sameEmail.status()).isEqualTo(429);
		assertThat(sameEmail.body()).contains("unpaid_holds");
		assertThat(book(ali, "11:00", "other@example.com", "0123456789").status()).isEqualTo(429);
		assertThat(statuses()).hasSize(2);
		assertThat(book(ali, "11:00").status()).isEqualTo(201);
	}

	@Test
	void paidAndExpiredHoldsDoNotCountAgainstTheCustomer() throws Exception {
		book(ali, "10:00", "a@example.com", "012-345 6789");
		book(ali, "10:30", "a@example.com", "012-345 6789");

		webhook(paid("evt_1", "cs_1"), SECRET);
		assertThat(book(ali, "11:00", "a@example.com", "012-345 6789").status()).isEqualTo(201);

		runOutTheHolds();
		assertThat(book(ali, "11:30", "a@example.com", "012-345 6789").status()).isEqualTo(201);
	}

	@Test
	void limitsBookingAttemptsFromOneAddressIncludingBadOnes() throws Exception {
		for (int i = 0; i < 5; i++) {
			assertThat(send("{}").status()).isEqualTo(400);
		}
		mvc.perform(post("/api/bookings").contentType(MediaType.APPLICATION_JSON)
				.header("X-Forwarded-For", "203.0.113.9")
				.content("{}"))
				.andExpect(status().isTooManyRequests())
				.andExpect(header().string("Retry-After", "600"))
				.andExpect(content().json("{\"code\":\"rate_limited\"}"));
		assertThat(book(ali, "10:00").status()).isEqualTo(429);

		assertThat(statuses()).isEmpty();
		verify(payments, never()).createCheckout(any());
		mvc.perform(post("/api/bookings").contentType(MediaType.APPLICATION_JSON)
				.header("CF-Connecting-IP", "203.0.113.9")
				.content("{}"))
				.andExpect(status().isBadRequest());
	}

	@Test
	void limitsLookupsButNeverTheWebhook() throws Exception {
		for (int i = 0; i < 30; i++) {
			mvc.perform(get("/api/manage/nothing")).andExpect(status().isNotFound());
		}
		mvc.perform(get("/api/manage/nothing")).andExpect(status().isTooManyRequests());

		for (int i = 0; i < 60; i++) {
			mvc.perform(get("/api/bookings/status").param("sessionId", "cs_none")).andExpect(status().isNotFound());
		}
		mvc.perform(get("/api/bookings/status").param("sessionId", "cs_none"))
				.andExpect(status().isTooManyRequests());

		for (int i = 0; i < 70; i++) {
			assertThat(webhook(paid("evt_" + i, "cs_99"), SECRET)).isEqualTo(200);
		}
	}

	@Test
	void aRepeatedRequestGetsTheSamePaymentPage() throws Exception {
		var first = bookWithKey(ali, "10:00", "key-aaaaaaaa");
		var again = bookWithKey(ali, "10:00", "key-aaaaaaaa");

		assertThat(first.status()).isEqualTo(201);
		assertThat(again.status()).isEqualTo(201);
		assertThat(again.body()).isEqualTo(first.body()).contains("https://checkout.example/cs_1");
		assertThat(statuses()).containsExactly("PENDING_PAYMENT");
		verify(payments, times(1)).createCheckout(any());
	}

	@Test
	void aRepeatDoesNotHoldASecondBarberWhenAnyoneIsFree() throws Exception {
		barber("Siva");

		bookWithKey(null, "10:00", "key-aaaaaaaa");
		assertThat(bookWithKey(null, "10:00", "key-aaaaaaaa").status()).isEqualTo(201);

		assertThat(statuses()).hasSize(1);
		verify(payments, times(1)).createCheckout(any());
	}

	@Test
	void twoIdenticalRequestsAtTheSameMomentMakeOneBooking() {
		var results = IntStream.range(0, 2).parallel().mapToObj(i -> {
			try {
				return bookWithKey(ali, "10:00", "key-aaaaaaaa");
			}
			catch (Exception ex) {
				throw new IllegalStateException(ex);
			}
		}).toList();

		assertThat(results).allSatisfy(result -> assertThat(result.status()).isIn(201, 409));
		assertThat(results).anySatisfy(result -> assertThat(result.status()).isEqualTo(201));
		assertThat(results.stream().filter(result -> result.status() == 409))
				.allSatisfy(result -> assertThat(result.body()).contains("in_progress"));
		assertThat(statuses()).containsExactly("PENDING_PAYMENT");
		verify(payments, times(1)).createCheckout(any());
	}

	@Test
	void aRepeatWhileTheFirstIsStillStartingPaymentIsToldToWait() throws Exception {
		var during = new AtomicReference<Response>();
		when(payments.createCheckout(any())).thenAnswer(call -> {
			during.set(bookWithKey(ali, "10:00", "key-aaaaaaaa"));
			return new PaymentGateway.CheckoutPage("cs_1", "https://checkout.example/cs_1");
		});

		assertThat(bookWithKey(ali, "10:00", "key-aaaaaaaa").status()).isEqualTo(201);

		assertThat(during.get().status()).isEqualTo(409);
		assertThat(during.get().body()).contains("in_progress");
		assertThat(statuses()).containsExactly("PENDING_PAYMENT");
	}

	@Test
	void aRepeatAfterPaymentLeadsToTheSuccessPage() throws Exception {
		bookWithKey(ali, "10:00", "key-aaaaaaaa");
		webhook(paid("evt_1", "cs_1"), SECRET);

		var again = bookWithKey(ali, "10:00", "key-aaaaaaaa");

		assertThat(again.status()).isEqualTo(201);
		assertThat(again.body()).contains("/booking/success?session_id=cs_1");
		assertThat(statuses()).containsExactly("CONFIRMED");
		verify(payments, times(1)).createCheckout(any());
	}

	@Test
	void aRepeatAfterTheHoldRanOutMakesANewBooking() throws Exception {
		bookWithKey(ali, "10:00", "key-aaaaaaaa");
		runOutTheHolds();

		var again = bookWithKey(ali, "10:00", "key-aaaaaaaa");

		assertThat(again.status()).isEqualTo(201);
		assertThat(again.body()).contains("https://checkout.example/cs_2");
		assertThat(statuses()).containsExactly("EXPIRED", "PENDING_PAYMENT");
	}

	@Test
	void aRepeatAfterTheProviderFailedMakesANewBooking() throws Exception {
		when(payments.createCheckout(any())).thenThrow(new IllegalStateException("down"))
				.thenReturn(new PaymentGateway.CheckoutPage("cs_9", "https://checkout.example/cs_9"));

		assertThat(bookWithKey(ali, "10:00", "key-aaaaaaaa").status()).isEqualTo(502);
		assertThat(bookWithKey(ali, "10:00", "key-aaaaaaaa").status()).isEqualTo(201);

		assertThat(statuses()).containsExactly("EXPIRED", "PENDING_PAYMENT");
	}

	@Test
	void theSameKeyWithOtherDetailsIsRefused() throws Exception {
		bookWithKey(ali, "10:00", "key-aaaaaaaa");

		var other = bookWithKey(ali, "10:30", "key-aaaaaaaa");

		assertThat(other.status()).isEqualTo(422);
		assertThat(other.body()).contains("key_reused");
		assertThat(statuses()).containsExactly("PENDING_PAYMENT");
	}

	@Test
	void aRepeatDoesNotCountAsAnotherUnpaidHold() throws Exception {
		send(json(ali, "10:00", "a@example.com", "012-345 6789"), "key-aaaaaaaa");
		book(ali, "10:30", "a@example.com", "012-345 6789");

		var again = send(json(ali, "10:00", "a@example.com", "012-345 6789"), "key-aaaaaaaa");

		assertThat(again.status()).isEqualTo(201);
		assertThat(again.body()).contains("cs_1");
		assertThat(book(ali, "11:00", "a@example.com", "012-345 6789").status()).isEqualTo(429);
	}

	@Test
	void aRepeatStillCountsTowardsTheAttemptLimit() throws Exception {
		bookWithKey(ali, "10:00", "key-aaaaaaaa");
		for (int i = 0; i < 4; i++) {
			assertThat(bookWithKey(ali, "10:00", "key-aaaaaaaa").status()).isEqualTo(201);
		}

		assertThat(bookWithKey(ali, "10:00", "key-aaaaaaaa").status()).isEqualTo(429);
	}

	@Test
	void refusesAMalformedKeyAndWorksWithoutOne() throws Exception {
		assertThat(bookWithKey(ali, "10:00", "no good!").status()).isEqualTo(400);
		assertThat(bookWithKey(ali, "10:00", "x").status()).isEqualTo(400);
		assertThat(statuses()).isEmpty();
		assertThat(book(ali, "10:00").status()).isEqualTo(201);
	}

	private Response bookWithKey(Long barberId, String time, String key) throws Exception {
		return send(json(barberId, time, "key@example.com", "012-111 2222"), key);
	}

	private Response book(Long barberId, String time) throws Exception {
		int n = customers.incrementAndGet();
		return book(barberId, time, "c" + n + "@example.com", "012-000 %04d".formatted(n));
	}

	private Response book(Long barberId, String time, String email, String phone) throws Exception {
		return send(json(barberId, time, email, phone));
	}

	private String json(Long barberId, String time, String email, String phone) {
		return """
				{"serviceId":%d,"barberId":%s,"startsAt":"2027-01-04T%s:00+08:00",
				 "name":"Test","phone":"%s","email":"%s"}
				""".formatted(service, barberId, time, phone, email);
	}

	private Response send(String json) throws Exception {
		return send(json, null);
	}

	private Response send(String json, String key) throws Exception {
		var request = post("/api/bookings").contentType(MediaType.APPLICATION_JSON).content(json);
		if (key != null) {
			request.header("Idempotency-Key", key);
		}
		var response = mvc.perform(request).andReturn().getResponse();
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
