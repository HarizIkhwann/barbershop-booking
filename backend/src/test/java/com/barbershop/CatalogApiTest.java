package com.barbershop;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

@Import(TestcontainersConfiguration.class)
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class CatalogApiTest {

	@Autowired
	MockMvc mvc;

	@Autowired
	JdbcTemplate jdbc;

	@Test
	void listsOnlyActiveServicesWithoutLogin() throws Exception {
		jdbc.update("INSERT INTO service (name, duration_min, price_sen) VALUES ('Haircut', 30, 2500)");
		jdbc.update("INSERT INTO service (name, duration_min, price_sen, active) VALUES ('Old', 30, 2000, false)");
		long id = jdbc.queryForObject("SELECT id FROM service WHERE name = 'Haircut'", Long.class);

		mvc.perform(get("/api/services"))
				.andExpect(status().isOk())
				.andExpect(content().json(
						"[{\"id\":" + id + ",\"name\":\"Haircut\",\"durationMin\":30,\"priceSen\":2500}]",
						JsonCompareMode.STRICT));
	}

	@Test
	void listsOnlyActiveBarbersWithoutLogin() throws Exception {
		long ali = barber("ali@example.com", "Ali", true);
		barber("gone@example.com", "Gone", false);

		mvc.perform(get("/api/barbers"))
				.andExpect(status().isOk())
				.andExpect(content().json("[{\"id\":" + ali + ",\"displayName\":\"Ali\"}]", JsonCompareMode.STRICT));
	}

	@Test
	void pageFilesDoNotNeedLogin() throws Exception {
		// No page is built into the test classpath, so "not found" is the expected answer.
		mvc.perform(get("/assets/missing.js"))
				.andExpect(status().isNotFound());
	}

	@Test
	void otherEndpointsNeedLogin() throws Exception {
		mvc.perform(get("/api/staff/bookings"))
				.andExpect(status().isUnauthorized());
	}

	private long barber(String email, String name, boolean active) {
		long staff = jdbc.queryForObject(
				"INSERT INTO staff_user (email, password_hash, role) VALUES (?, 'x', 'BARBER') RETURNING id",
				Long.class, email);
		return jdbc.queryForObject(
				"INSERT INTO barber (staff_user_id, display_name, active) VALUES (?, ?, ?) RETURNING id",
				Long.class, staff, name, active);
	}

}
