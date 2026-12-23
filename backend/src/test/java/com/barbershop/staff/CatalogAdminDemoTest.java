package com.barbershop.staff;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;

import com.barbershop.TestcontainersConfiguration;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;

/** On the public demo the owner can edit for real, but cannot empty the booking page or fill the database. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = { "app.demo=true", "app.demo-login.email=ali@example.com",
		"app.demo-login.password=barber-demo", "app.demo-login.owner-email=owner@example.com",
		"app.limits.max-services=3", "app.limits.max-barbers=3" })
class CatalogAdminDemoTest extends CatalogAdminSupport {

	@TestBean(name = "shopClock")
	Clock shopClock;

	static Clock shopClock() {
		return clock();
	}

	private static String service(String name, boolean active) {
		return json("name", text(name), "durationMin", "30", "priceSen", "2500", "active", String.valueOf(active));
	}

	private static String barber(String name, String email, boolean active) {
		return json("displayName", text(name), "email", text(email), "active", String.valueOf(active));
	}

	@Test
	void theLastActiveServiceCannotBeTurnedOff() throws Exception {
		loginAsOwner();

		var refused = replace("/api/admin/services/1", service("Haircut", false));

		assertThat(refused.status()).isEqualTo(409);
		assertThat(refused.body()).isEqualTo("{\"code\":\"last_active\"}");
		assertThat(publicGet("/api/services")).contains("Haircut");

		write("/api/admin/services", json("name", text("Shave"), "durationMin", "30", "priceSen", "3000"));
		assertThat(replace("/api/admin/services/1", service("Haircut", false)).status()).isEqualTo(200);
		assertThat(replace("/api/admin/services/2", service("Shave", false)).status()).as("now Shave is the last")
			.isEqualTo(409);
		assertThat(replace("/api/admin/services/1", service("Haircut", true)).status()).isEqualTo(200);
	}

	@Test
	void theLastActiveBarberCannotBeTurnedOff() throws Exception {
		loginAsOwner();

		jdbc.update("UPDATE barber SET active = false WHERE id = ?", ali);
		var refused = replace("/api/admin/barbers/" + siva, barber("Siva", "siva@example.com", false));

		assertThat(refused.status()).isEqualTo(409);
		assertThat(refused.body()).isEqualTo("{\"code\":\"last_active\"}");
		assertThat(publicGet("/api/barbers")).contains("Siva");
	}

	@Test
	void thereAreCapsOnServicesAndBarbersTurnedOffOnesIncluded() throws Exception {
		loginAsOwner();
		String extra = json("name", text("Shave"), "durationMin", "30", "priceSen", "3000");

		assertThat(write("/api/admin/services", extra).status()).isEqualTo(201);
		assertThat(write("/api/admin/services", json("name", text("Colour"), "durationMin", "60", "priceSen", "9000"))
			.status()).isEqualTo(201);
		var services = write("/api/admin/services", json("name", text("Perm"), "durationMin", "60", "priceSen", "9000"));
		assertThat(services.status()).isEqualTo(409);
		assertThat(services.body()).isEqualTo("{\"code\":\"too_many\"}");

		assertThat(write("/api/admin/barbers", json("displayName", text("Raj"), "email", text("raj@example.com"),
				"password", text("long-enough"))).status()).isEqualTo(201);
		assertThat(replace("/api/admin/barbers/" + siva, barber("Siva", "siva@example.com", false)).status())
			.isEqualTo(200);
		var barbers = write("/api/admin/barbers", json("displayName", text("Lim"), "email", text("lim@example.com"),
				"password", text("long-enough")));
		assertThat(barbers.status()).isEqualTo(409);
		assertThat(barbers.body()).isEqualTo("{\"code\":\"too_many\"}");
	}

	@Test
	void thePublishedLoginCannotBeBroken() throws Exception {
		loginAsOwner();
		String url = "/api/admin/barbers/" + ali;
		String newPassword = json("displayName", text("Ali"), "email", text("ali@example.com"), "active", "true",
				"newPassword", text("hijacked-1"));

		for (String change : new String[] { newPassword, barber("Ali", "other@example.com", true),
				barber("Ali", "ali@example.com", false) }) {
			var refused = replace(url, change);
			assertThat(refused.status()).as(change).isEqualTo(409);
			assertThat(refused.body()).as(change).isEqualTo("{\"code\":\"demo_login\"}");
		}

		assertThat(replace(url, barber("Ali Hassan", "ali@example.com", true)).status()).as("a new name is fine")
			.isEqualTo(200);
		assertThat(replace("/api/admin/barbers/" + siva, barber("Siva", "siva2@example.com", true)).status())
			.as("other barbers can still change").isEqualTo(200);
		write("/api/staff/logout", "");
		assertThat(login("ali@example.com", "secret-password").status()).isEqualTo(200);
	}

	@Test
	void customersInTheClashListAreMasked() throws Exception {
		booking(siva, "CONFIRMED", "2027-01-08T11:00:00+08:00");
		loginAsOwner();

		var refused = replace("/api/admin/barbers/" + siva, barber("Siva", "siva@example.com", false));

		assertThat(refused.status()).isEqualTo(409);
		assertThat(refused.body()).contains("Aina R.").doesNotContain("Aina binti Rahman", "012-345 6789");
	}

}
