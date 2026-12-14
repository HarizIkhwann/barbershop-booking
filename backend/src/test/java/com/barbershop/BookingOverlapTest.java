package com.barbershop;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@Transactional
class BookingOverlapTest {

	@Autowired
	JdbcTemplate jdbc;

	@Test
	void backToBackIsAllowedButOverlapIsRefused() {
		long staff = insert("INSERT INTO staff_user (email, password_hash, role) VALUES ('a@example.com', 'x', 'BARBER') RETURNING id");
		long barber = insert("INSERT INTO barber (staff_user_id, display_name) VALUES (" + staff + ", 'Ali') RETURNING id");
		long service = insert("INSERT INTO service (name, duration_min, price_sen) VALUES ('Haircut', 30, 2500) RETURNING id");

		book(barber, service, "10:00", "10:30", "a");

		assertThatCode(() -> book(barber, service, "10:30", "11:00", "b")).doesNotThrowAnyException();
		assertThatThrownBy(() -> book(barber, service, "10:15", "10:45", "c"))
				.isInstanceOf(DataIntegrityViolationException.class)
				.hasMessageContaining("no_overlap");
	}

	private long insert(String sql) {
		return jdbc.queryForObject(sql, Long.class);
	}

	private void book(long barber, long service, String from, String to, String token) {
		jdbc.update("""
				INSERT INTO booking (barber_id, service_id, customer_name, phone, email, starts_at, ends_at,
				                     status, manage_token_hash, price_sen, deposit_sen)
				VALUES (?, ?, 'Test', '0100000000', 't@example.com', ?::timestamptz, ?::timestamptz,
				        'CONFIRMED', ?, 2500, 1000)
				""", barber, service, "2027-01-04 " + from + "+08", "2027-01-04 " + to + "+08", token);
	}
}
