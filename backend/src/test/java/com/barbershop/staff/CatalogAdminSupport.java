package com.barbershop.staff;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.password.PasswordEncoder;

/** A shop with an owner, two barbers working every day 10:00 to 20:00, and one 30 minute service. */
abstract class CatalogAdminSupport extends StaffSupport {

	@Autowired
	PasswordEncoder passwords;

	long ali;

	long siva;

	@BeforeEach
	void shop() {
		ali = barber("ali@example.com", "Ali");
		siva = barber("siva@example.com", "Siva");
		jdbc.update("INSERT INTO service (name, duration_min, price_sen) VALUES ('Haircut', 30, 2500)");
		jdbc.update("""
				INSERT INTO working_hours (barber_id, weekday, start_time, end_time)
				SELECT b.id, d, TIME '10:00', TIME '20:00' FROM barber b CROSS JOIN generate_series(1, 7) d
				""");
		jdbc.update("INSERT INTO staff_user (email, password_hash, role) VALUES ('owner@example.com', ?, 'ADMIN')",
				passwords.encode("secret-password"));
	}

	void loginAsOwner() throws Exception {
		login("owner@example.com", "secret-password");
	}

	long barber(String email, String name) {
		long staff = jdbc.queryForObject(
				"INSERT INTO staff_user (email, password_hash, role) VALUES (?, ?, 'BARBER') RETURNING id", Long.class,
				email, passwords.encode("secret-password"));
		return jdbc.queryForObject("INSERT INTO barber (staff_user_id, display_name) VALUES (?, ?) RETURNING id",
				Long.class, staff, name);
	}

	/** A 30 minute booking of service 1. Its secret link token is "token-" and the booking's id. */
	long booking(long barber, String status, String startsAt) {
		long id = jdbc.queryForObject("""
				INSERT INTO booking (barber_id, service_id, customer_name, phone, email, starts_at, ends_at, status,
				                     manage_token_hash, price_sen, deposit_sen)
				VALUES (?, 1, 'Aina binti Rahman', '012-345 6789', 'guest@example.com', ?::timestamptz,
				        ?::timestamptz + interval '30 minutes', ?, gen_random_uuid()::text, 2500, 1000)
				RETURNING id
				""", Long.class, barber, startsAt, startsAt, status);
		jdbc.update("UPDATE booking SET manage_token_hash = encode(sha256(convert_to(?, 'UTF8')), 'hex') WHERE id = ?",
				"token-" + id, id);
		return id;
	}

	String publicGet(String path) throws Exception {
		return mvc.perform(get(path)).andReturn().getResponse().getContentAsString();
	}

	int publicStatus(String path) throws Exception {
		return mvc.perform(get(path)).andReturn().getResponse().getStatus();
	}

	static String json(String... pairs) {
		StringBuilder out = new StringBuilder("{");
		for (int i = 0; i < pairs.length; i += 2) {
			out.append(i > 0 ? "," : "").append('"').append(pairs[i]).append("\":").append(pairs[i + 1]);
		}
		return out.append('}').toString();
	}

	static String text(String value) {
		return '"' + value + '"';
	}

}
