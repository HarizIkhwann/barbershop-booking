package com.barbershop;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class AvailabilityApiTest {

	/** 09:00 on Monday 4 January 2027 in the shop. */
	@TestBean(name = "shopClock")
	Clock clock;

	static Clock clock() {
		return Clock.fixed(Instant.parse("2027-01-04T01:00:00Z"), ZoneId.of("Asia/Kuala_Lumpur"));
	}

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcTemplate jdbc;

	long barber;

	long service;

	@BeforeEach
	void openFromTenToElevenOnMondays() {
		long staff = insert("INSERT INTO staff_user (email, password_hash, role) "
				+ "VALUES ('a@example.com', 'x', 'BARBER') RETURNING id");
		barber = insert("INSERT INTO barber (staff_user_id, display_name) VALUES (" + staff + ", 'Ali') RETURNING id");
		service = insert("INSERT INTO service (name, duration_min, price_sen) VALUES ('Haircut', 30, 2500) RETURNING id");
		jdbc.update("INSERT INTO working_hours (barber_id, weekday, start_time, end_time) VALUES (?, 1, '10:00', '11:00')",
				barber);
	}

	@Test
	void returnsShopTimesWithoutLogin() throws Exception {
		expect("2027-01-04", "10:00", "10:15", "10:30");
	}

	@Test
	void confirmedBookingBlocksItsTime() throws Exception {
		// 02:00 UTC is 10:00 in the shop.
		book("CONFIRMED", null);

		expect("2027-01-04", "10:30");
	}

	@Test
	void unpaidHoldBlocksOnlyUntilItRunsOut() throws Exception {
		book("PENDING_PAYMENT", "2027-01-04T01:05:00Z");
		expect("2027-01-04", "10:30");

		jdbc.update("UPDATE booking SET hold_expires_at = '2027-01-04T00:59:00Z'");
		expect("2027-01-04", "10:00", "10:15", "10:30");
	}

	@Test
	void expiredBookingDoesNotBlock() throws Exception {
		book("EXPIRED", null);

		expect("2027-01-04", "10:00", "10:15", "10:30");
	}

	@Test
	void timeOffBlocksItsTime() throws Exception {
		jdbc.update("INSERT INTO time_off (barber_id, starts_at, ends_at) "
				+ "VALUES (?, '2027-01-03T00:00:00Z', '2027-01-04T02:30:00Z')", barber);

		expect("2027-01-04", "10:30");
	}

	@Test
	void dayWithoutWorkingHoursHasNoSlots() throws Exception {
		expect("2027-01-05");
	}

	@Test
	void bookingWindowEndsFourteenDaysAhead() throws Exception {
		expect("2027-01-18", "10:00", "10:15", "10:30");
		expectStatus(400, "serviceId=" + service + "&date=2027-01-19");
	}

	@Test
	void rejectsBadRequests() throws Exception {
		expectStatus(400, "serviceId=" + service + "&date=2027-01-03");
		expectStatus(400, "serviceId=" + service + "&date=tomorrow");
		expectStatus(400, "serviceId=" + service);
		expectStatus(404, "serviceId=999999&date=2027-01-04");
		expectStatus(404, "serviceId=" + service + "&date=2027-01-04&barberId=999999");
	}

	private void expect(String date, String... times) throws Exception {
		var slots = new StringBuilder();
		for (String time : times) {
			slots.append(slots.isEmpty() ? "" : ",").append('"').append(date).append('T').append(time).append(":00+08:00\"");
		}
		mvc.perform(get("/api/availability?serviceId=" + service + "&date=" + date + "&barberId=" + barber))
				.andExpect(status().isOk())
				.andExpect(content().json("{\"slots\":[" + slots + "]}", JsonCompareMode.STRICT));
	}

	private void expectStatus(int expected, String query) throws Exception {
		mvc.perform(get("/api/availability?" + query))
				.andExpect(status().is(expected));
	}

	private void book(String status, String holdExpiresAt) {
		jdbc.update("""
				INSERT INTO booking (barber_id, service_id, customer_name, phone, email, starts_at, ends_at,
				                     status, hold_expires_at, manage_token_hash, price_sen, deposit_sen)
				VALUES (?, ?, 'Test', '0100000000', 't@example.com', '2027-01-04T02:00:00Z', '2027-01-04T02:30:00Z',
				        ?, ?::timestamptz, 'token', 2500, 1000)
				""", barber, service, status, holdExpiresAt);
	}

	private long insert(String sql) {
		return jdbc.queryForObject(sql, Long.class);
	}

}
