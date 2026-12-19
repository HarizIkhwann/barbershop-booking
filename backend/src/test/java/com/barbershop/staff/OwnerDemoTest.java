package com.barbershop.staff;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;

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

/** The public demo's owner: the published login works and customers are masked in the list. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = { "app.demo=true", "app.demo-login.email=ali@example.com",
		"app.demo-login.password=barber-demo", "app.demo-login.owner-email=owner@example.com" })
class OwnerDemoTest extends StaffSupport {

	@TestBean(name = "shopClock")
	Clock shopClock;

	static Clock shopClock() {
		return clock();
	}

	@Autowired
	DataSource database;

	@BeforeEach
	void sampleShop() {
		new ResourceDatabasePopulator(new ClassPathResource("db/demo/R__sample_data.sql")).execute(database);
	}

	@Test
	void theLoginPageIsToldBothLogins() throws Exception {
		assertThat(read("/api/staff/demo").body()).contains("ali@example.com", "barber-demo", "owner@example.com");
	}

	@Test
	void thePublishedPasswordLogsTheOwnerIn() throws Exception {
		assertThat(login("owner@example.com", "barber-demo").status()).isEqualTo(200);
		assertThat(read("/api/staff/me").body()).contains("\"role\":\"owner\"");
	}

	@Test
	void customersAreMaskedInTheOwnersList() throws Exception {
		jdbc.update("""
				INSERT INTO booking (barber_id, service_id, customer_name, phone, email, starts_at, ends_at, status,
				                     manage_token_hash, price_sen, deposit_sen)
				VALUES ((SELECT id FROM barber WHERE display_name = 'Ali'), 1, 'Mei Ling Tan', '012-345 6789',
				        'mei@example.com', '2027-01-08T15:00:00+08', '2027-01-08T15:30:00+08', 'CONFIRMED', 'h', 2500, 1000)
				""");
		login("owner@example.com", "barber-demo");

		String list = read("/api/admin/bookings").body();

		assertThat(list).contains("\"customerName\":\"Mei T.\"", "\"phone\":\"•••••••789\"", "\"email\":null")
			.doesNotContain("Ling", "345", "mei@example.com");
	}

}
