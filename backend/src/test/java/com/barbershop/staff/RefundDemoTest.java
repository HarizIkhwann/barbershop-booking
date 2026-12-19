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

/** On the public demo the owner always has a late payment to refund, and customers are masked. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = { "app.demo=true", "app.demo-login.email=ali@example.com",
		"app.demo-login.password=barber-demo", "app.demo-login.owner-email=owner@example.com" })
class RefundDemoTest extends StaffSupport {

	@TestBean(name = "shopClock")
	Clock shopClock;

	static Clock shopClock() {
		return clock();
	}

	@Autowired
	DataSource database;

	@BeforeEach
	void sampleShop() throws Exception {
		new ResourceDatabasePopulator(new ClassPathResource("db/demo/R__sample_data.sql")).execute(database);
		assertThat(login("owner@example.com", "barber-demo").status()).isEqualTo(200);
	}

	@Test
	void anEmptyDueListGetsOneMaskedSampleOnlyOnce() throws Exception {
		String first = read("/api/admin/refunds").body();
		String second = read("/api/admin/refunds").body();

		assertThat(first).contains("\"due\":1", "\"customerName\":\"Sample G.\"", "\"phone\":\"•••••••000\"",
				"\"email\":null", "\"sessionId\":\"cs_demo_", "\"amountSen\":1000",
				"\"startsAt\":\"2027-01-06T11:00:00+08:00\"")
			.doesNotContain("late@sample.invalid");
		assertThat(second).contains("\"due\":1");
		assertThat(jdbc.queryForObject("SELECT count(*) FROM payment", Integer.class)).isEqualTo(1);
		assertThat(jdbc.queryForObject("SELECT count(*) FROM booking WHERE status = 'EXPIRED'", Integer.class))
			.isEqualTo(1);
	}

	@Test
	void theSampleCanBeRecordedAndTheNextVisitMakesAnother() throws Exception {
		long payment = jdbc.queryForObject("SELECT (regexp_match(?, '\"paymentId\":(\\d+)'))[1]::bigint", Long.class,
				read("/api/admin/refunds").body());

		assertThat(write("/api/admin/refunds/" + payment + "/record", "{\"note\":\"practice\"}").status())
			.isEqualTo(200);
		assertThat(read("/api/admin/refunds?status=done").body()).contains("practice", "\"due\":0");
		assertThat(read("/api/admin/refunds").body()).contains("\"due\":1");
		assertThat(jdbc.queryForObject("SELECT count(*) FROM payment", Integer.class)).isEqualTo(2);
	}

	@Test
	void theSampleUsesNoBookableTime() throws Exception {
		read("/api/admin/refunds");

		assertThat(jdbc.queryForObject("""
				SELECT count(*) FROM booking WHERE status IN ('PENDING_PAYMENT', 'CONFIRMED', 'COMPLETED', 'NO_SHOW')
				""", Integer.class)).isZero();
	}

}
