package com.barbershop.payment;

import static org.assertj.core.api.Assertions.assertThat;

import com.barbershop.TestcontainersConfiguration;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/** A late duplicate of the paid event must not undo a refund the owner recorded. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class RefundedPaymentTest {

	@Autowired
	PaymentEvents events;

	@Autowired
	JdbcTemplate jdbc;

	@BeforeEach
	@AfterEach
	void empty() {
		jdbc.execute("TRUNCATE payment, webhook_event, booking, time_off, working_hours, service, barber, staff_user "
				+ "RESTART IDENTITY CASCADE");
	}

	@Test
	void aPaidEventAfterTheRefundWasRecordedChangesNothing() {
		long staff = jdbc.queryForObject(
				"INSERT INTO staff_user (email, password_hash, role) VALUES ('a@example.com', 'x', 'BARBER') RETURNING id",
				Long.class);
		jdbc.update("INSERT INTO barber (staff_user_id, display_name) VALUES (?, 'Ali')", staff);
		jdbc.update("INSERT INTO service (name, duration_min, price_sen) VALUES ('Haircut', 30, 2500)");
		jdbc.update("""
				INSERT INTO booking (barber_id, service_id, customer_name, phone, email, starts_at, ends_at, status,
				                     manage_token_hash, price_sen, deposit_sen)
				VALUES (1, 1, 'Guest', '012', 'g@example.com', '2027-01-06T10:00+08', '2027-01-06T10:30+08', 'EXPIRED', 'h', 2500, 1000)
				""");
		jdbc.update("""
				INSERT INTO payment (booking_id, stripe_session_id, amount_sen, status, paid_at, refunded_at, refunded_by)
				VALUES (1, 'cs_1', 1000, 'REFUNDED', now(), now(), 'owner@example.com')
				""");

		events.handle("""
				{"id":"evt_late","type":"checkout.session.completed","data":{"object":{"id":"cs_1",
				"payment_status":"paid","amount_total":1000,"currency":"myr","client_reference_id":"1"}}}
				""");

		assertThat(jdbc.queryForObject("SELECT status FROM payment", String.class)).isEqualTo("REFUNDED");
		assertThat(jdbc.queryForObject("SELECT status FROM booking", String.class)).isEqualTo("EXPIRED");
	}

}
