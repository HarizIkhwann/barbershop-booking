package com.barbershop.staff;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.time.Clock;

import com.barbershop.TestcontainersConfiguration;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.convention.TestBean;

/** The owner's services: adding, editing, turning off, and that old bookings are not disturbed. */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
class ServiceAdminTest extends CatalogAdminSupport {

	@TestBean(name = "shopClock")
	Clock shopClock;

	static Clock shopClock() {
		return clock();
	}

	private static String body(String name, String minutes, String price) {
		return json("name", text(name), "durationMin", minutes, "priceSen", price);
	}

	private static String edit(String name, String minutes, String price, boolean active) {
		return json("name", text(name), "durationMin", minutes, "priceSen", price, "active", String.valueOf(active));
	}

	@Test
	void onlyTheOwnerCanUseItAndWritesNeedTheCsrfToken() throws Exception {
		assertThat(read("/api/admin/services").status()).isEqualTo(401);

		login("ali@example.com", "secret-password");
		assertThat(read("/api/admin/services").status()).isEqualTo(403);
		assertThat(write("/api/admin/services", body("Shave", "30", "3000")).status()).isEqualTo(403);
		write("/api/staff/logout", "");

		loginAsOwner();
		assertThat(send(post("/api/admin/services").contentType("application/json").content(body("Shave", "30", "3000")))
			.status()).isEqualTo(403);
		assertThat(send(put("/api/admin/services/1").contentType("application/json")
			.content(edit("Haircut", "30", "2500", true))).status()).isEqualTo(403);
		assertThat(count()).isEqualTo(1);
	}

	@Test
	void aServiceIsAddedOnAndShowsOnTheBookingPage() throws Exception {
		loginAsOwner();

		var reply = write("/api/admin/services", body("  Hot towel shave  ", "45", "4500"));

		assertThat(reply.status()).isEqualTo(201);
		assertThat(reply.body()).contains("\"name\":\"Hot towel shave\"", "\"durationMin\":45", "\"priceSen\":4500",
				"\"active\":true");
		assertThat(publicGet("/api/services")).contains("Hot towel shave", "Haircut");
	}

	@Test
	void theListPutsActiveServicesFirst() throws Exception {
		loginAsOwner();
		write("/api/admin/services", body("Shave", "30", "3000"));
		replace("/api/admin/services/1", edit("Haircut", "30", "2500", false));

		String list = read("/api/admin/services").body();

		assertThat(list).contains("\"name\":\"Haircut\"", "\"active\":false");
		assertThat(list.indexOf("Shave")).isLessThan(list.indexOf("Haircut"));
	}

	@Test
	void badServicesAreRefusedAndNothingIsSaved() throws Exception {
		loginAsOwner();

		assertThat(write("/api/admin/services", body("   ", "30", "3000")).status()).as("blank name").isEqualTo(400);
		assertThat(write("/api/admin/services", body("x".repeat(61), "30", "3000")).status()).as("long name").isEqualTo(400);
		assertThat(write("/api/admin/services", body("A", "10", "3000")).status()).as("too short").isEqualTo(400);
		assertThat(write("/api/admin/services", body("A", "255", "3000")).status()).as("too long").isEqualTo(400);
		assertThat(write("/api/admin/services", body("A", "20", "3000")).status()).as("not in steps of 15").isEqualTo(400);
		assertThat(write("/api/admin/services", body("A", "30", "999")).status()).as("under the deposit").isEqualTo(400);
		assertThat(write("/api/admin/services", body("A", "30", "100001")).status()).as("over RM1,000").isEqualTo(400);
		assertThat(write("/api/admin/services", "{}").status()).as("nothing given").isEqualTo(400);
		assertThat(count()).isEqualTo(1);

		assertThat(write("/api/admin/services", body("A", "15", "1000")).status()).as("smallest allowed").isEqualTo(201);
		assertThat(write("/api/admin/services", body("B", "240", "100000")).status()).as("largest allowed").isEqualTo(201);
	}

	@Test
	void aNameCannotBeUsedTwiceIgnoringCase() throws Exception {
		loginAsOwner();
		write("/api/admin/services", body("Shave", "30", "3000"));

		var added = write("/api/admin/services", body("sHAVE", "30", "3000"));
		var renamed = replace("/api/admin/services/1", edit("shave", "30", "2500", true));
		var same = replace("/api/admin/services/1", edit("HAIRCUT", "30", "2500", true));

		assertThat(added.status()).isEqualTo(409);
		assertThat(added.body()).isEqualTo("{\"code\":\"name_taken\"}");
		assertThat(renamed.status()).isEqualTo(409);
		assertThat(same.status()).as("its own name in other letters").isEqualTo(200);
		assertThat(count()).isEqualTo(2);
	}

	@Test
	void aServiceCanBeEditedTurnedOffAndOnAgain() throws Exception {
		loginAsOwner();

		var edited = replace("/api/admin/services/1", edit("Classic cut", "45", "3000", true));
		assertThat(edited.body()).contains("\"name\":\"Classic cut\"", "\"durationMin\":45", "\"priceSen\":3000");
		assertThat(publicGet("/api/services")).contains("Classic cut", "\"priceSen\":3000");

		replace("/api/admin/services/1", edit("Classic cut", "45", "3000", false));
		assertThat(publicGet("/api/services")).isEqualTo("[]");
		assertThat(publicStatus("/api/availability?serviceId=1&date=2027-01-08")).as("cannot be booked").isEqualTo(404);

		replace("/api/admin/services/1", edit("Classic cut", "45", "3000", true));
		assertThat(publicGet("/api/services")).contains("Classic cut");
		assertThat(replace("/api/admin/services/999", edit("A", "30", "3000", true)).status()).isEqualTo(404);
	}

	@Test
	void aBookingKeepsItsPriceAndLengthWhenTheServiceChanges() throws Exception {
		long booking = booking(ali, "CONFIRMED", "2027-01-08T11:00:00+08:00");
		loginAsOwner();

		replace("/api/admin/services/1", edit("Haircut", "60", "9000", true));

		assertThat(jdbc.queryForObject("SELECT price_sen FROM booking WHERE id = ?", Integer.class, booking))
			.isEqualTo(2500);
		assertThat(read("/api/admin/bookings").body()).contains("\"priceSen\":2500", "2027-01-08T11:30:00+08:00");
	}

	@Test
	void aBookingForATurnedOffServiceCanStillBeMoved() throws Exception {
		long booking = booking(ali, "CONFIRMED", "2027-01-08T11:00:00+08:00");
		loginAsOwner();
		replace("/api/admin/services/1", edit("Haircut", "30", "2500", false));

		String ownerSlots = read("/api/admin/bookings/" + booking + "/slots?date=2027-01-09&barberId=" + ali).body();
		var ownerMove = write("/api/admin/bookings/" + booking + "/move",
				"{\"startsAt\":\"2027-01-09T14:00:00+08:00\",\"barberId\":" + ali + "}");
		String customerSlots = publicGet("/api/manage/token-" + booking + "/slots?date=2027-01-10");

		assertThat(ownerSlots).contains("2027-01-09T10:00:00+08:00");
		assertThat(ownerMove.status()).isEqualTo(200);
		assertThat(customerSlots).contains("2027-01-10T10:00:00+08:00");
	}

	@Test
	void outsideTheDemoTheLastServiceCanBeTurnedOff() throws Exception {
		loginAsOwner();

		assertThat(replace("/api/admin/services/1", edit("Haircut", "30", "2500", false)).status()).isEqualTo(200);
	}

	private int count() {
		return jdbc.queryForObject("SELECT count(*) FROM service", Integer.class);
	}

}
