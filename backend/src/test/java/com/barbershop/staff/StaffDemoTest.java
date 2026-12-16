package com.barbershop.staff;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;

import javax.sql.DataSource;

import com.barbershop.TestcontainersConfiguration;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;

/** The public demo: the published password works, customers are masked and there is something to close. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = { "app.demo=true", "app.demo-login.email=ali@example.com",
		"app.demo-login.password=barber-demo" })
class StaffDemoTest extends StaffSupport {

	@TestBean(name = "shopClock")
	Clock shopClock;

	static Clock shopClock() {
		return clock();
	}

	@Autowired
	DataSource database;

	@BeforeEach
	void sampleShop() {
		// The accounts as they were before there was a login, then the real sample data on top.
		jdbc.update("INSERT INTO staff_user (email, password_hash, role) VALUES ('ali@example.com', '!', 'BARBER')");
		new ResourceDatabasePopulator(new ClassPathResource("db/demo/R__sample_data.sql")).execute(database);
	}

	@Test
	void thePublishedPasswordWorks() throws Exception {
		assertThat(read("/api/staff/demo").body()).contains("ali@example.com", "barber-demo");

		assertThat(login("ali@example.com", "barber-demo").status()).isEqualTo(200);
		assertThat(login("siva@example.com", "barber-demo").status()).isEqualTo(200);
	}

	@Test
	void customersAreMaskedInTheAnswerItself() throws Exception {
		jdbc.update("""
				INSERT INTO booking (barber_id, service_id, customer_name, phone, email, starts_at, ends_at, status,
				                     manage_token_hash, price_sen, deposit_sen)
				VALUES ((SELECT id FROM barber WHERE display_name = 'Ali'), 1, 'Mei Ling Tan', '012-345 6789',
				        'mei@example.com', '2027-01-07T15:00:00+08', '2027-01-07T15:30:00+08', 'CONFIRMED', 'h', 2500, 1000)
				""");
		login("ali@example.com", "barber-demo");

		String day = read("/api/staff/bookings").body();

		assertThat(day).contains("\"customerName\":\"Mei T.\"", "\"phone\":\"•••••••789\"", "\"email\":null")
			.doesNotContain("Ling", "345", "mei@example.com");
	}

	@Test
	void finishedSampleVisitsAreMadeOnceADay() throws Exception {
		login("ali@example.com", "barber-demo");

		String day = read("/api/staff/bookings").body();
		read("/api/staff/bookings");

		assertThat(day).contains("Aina R.", "Daniel L.", "Kumar R.", "\"actions\":[\"COMPLETED\",\"NO_SHOW\"]");
		assertThat(samples()).isEqualTo(3);
		assertThat(jdbc.queryForObject("SELECT max(ends_at) <= ? FROM booking", Boolean.class,
				java.sql.Timestamp.from(NOW.get()))).isTrue();
	}

	@Test
	void beforeAnyVisitCouldFinishTheyGoOnTheLastWorkingDay() throws Exception {
		NOW.set(Instant.parse("2027-01-10T01:00:00Z")); // Sunday 09:00
		login("ali@example.com", "barber-demo");

		read("/api/staff/bookings");

		assertThat(read("/api/staff/bookings?date=2027-01-09").body()).contains("2027-01-09T10:00:00+08:00");
		assertThat(samples()).isEqualTo(3);
	}

	@Test
	void sampleVisitsStepAroundRealBookings() throws Exception {
		jdbc.update("""
				INSERT INTO booking (barber_id, service_id, customer_name, phone, email, starts_at, ends_at, status,
				                     manage_token_hash, price_sen, deposit_sen)
				VALUES ((SELECT id FROM barber WHERE display_name = 'Ali'), 1, 'Real', '0123456789', 'r@example.com',
				        '2027-01-07T10:00:00+08', '2027-01-07T11:00:00+08', 'CONFIRMED', 'h', 2500, 1000)
				""");
		login("ali@example.com", "barber-demo");

		assertThat(read("/api/staff/bookings").body()).contains("2027-01-07T11:00:00+08:00");
		assertThat(samples()).isEqualTo(3);
	}

	private int samples() {
		return jdbc.queryForObject("SELECT count(*) FROM booking WHERE email LIKE '%@sample.invalid'", Integer.class);
	}

}
