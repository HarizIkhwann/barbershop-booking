package com.barbershop.booking;

import java.time.LocalTime;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Reads and writes barbers, their logins and their weekly hours. It starts no transactions: its callers do. */
@Repository
class BarberAdminRepository {

	record Barber(long id, long staffUserId, String displayName, String email, boolean active) {
	}

	record Shift(long barberId, int weekday, LocalTime start, LocalTime end) {
	}

	private final JdbcClient jdbc;

	BarberAdminRepository(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	List<Barber> all() {
		return jdbc.sql("""
				SELECT b.id, b.staff_user_id, b.display_name, u.email, b.active
				FROM barber b JOIN staff_user u ON u.id = b.staff_user_id
				ORDER BY b.active DESC, b.id
				""").query(BarberAdminRepository::barber).list();
	}

	/** Locks the barber's row until the surrounding transaction ends. */
	Optional<Barber> lock(long barberId) {
		return jdbc.sql("""
				SELECT b.id, b.staff_user_id, b.display_name, u.email, b.active
				FROM barber b JOIN staff_user u ON u.id = b.staff_user_id
				WHERE b.id = :id FOR UPDATE OF b
				""").param("id", barberId).query(BarberAdminRepository::barber).optional();
	}

	Optional<Barber> find(long barberId) {
		return jdbc.sql("""
				SELECT b.id, b.staff_user_id, b.display_name, u.email, b.active
				FROM barber b JOIN staff_user u ON u.id = b.staff_user_id WHERE b.id = :id
				""").param("id", barberId).query(BarberAdminRepository::barber).optional();
	}

	int count() {
		return jdbc.sql("SELECT count(*) FROM barber").query(Integer.class).single();
	}

	int countActive() {
		return jdbc.sql("SELECT count(*) FROM barber WHERE active").query(Integer.class).single();
	}

	boolean emailTaken(String email, long exceptStaffUserId) {
		return jdbc.sql("SELECT EXISTS (SELECT 1 FROM staff_user WHERE lower(email) = lower(:email) AND id <> :id)")
				.param("email", email)
				.param("id", exceptStaffUserId)
				.query(Boolean.class)
				.single();
	}

	long insertStaffUser(String email, String passwordHash) {
		return jdbc.sql("INSERT INTO staff_user (email, password_hash, role) VALUES (:email, :hash, 'BARBER') RETURNING id")
				.param("email", email)
				.param("hash", passwordHash)
				.query(Long.class)
				.single();
	}

	long insertBarber(long staffUserId, String displayName) {
		return jdbc.sql("INSERT INTO barber (staff_user_id, display_name) VALUES (:staff, :name) RETURNING id")
				.param("staff", staffUserId)
				.param("name", displayName)
				.query(Long.class)
				.single();
	}

	void updateBarber(long barberId, String displayName, boolean active) {
		jdbc.sql("UPDATE barber SET display_name = :name, active = :active WHERE id = :id")
				.param("name", displayName)
				.param("active", active)
				.param("id", barberId)
				.update();
	}

	void updateEmail(long staffUserId, String email) {
		jdbc.sql("UPDATE staff_user SET email = :email WHERE id = :id")
				.param("email", email)
				.param("id", staffUserId)
				.update();
	}

	void updatePassword(long staffUserId, String passwordHash) {
		jdbc.sql("UPDATE staff_user SET password_hash = :hash WHERE id = :id")
				.param("hash", passwordHash)
				.param("id", staffUserId)
				.update();
	}

	List<Shift> shifts() {
		return jdbc.sql("""
				SELECT barber_id, weekday, start_time, end_time FROM working_hours
				ORDER BY barber_id, weekday, start_time
				""").query((rs, i) -> new Shift(rs.getLong("barber_id"), rs.getInt("weekday"),
				rs.getObject("start_time", LocalTime.class), rs.getObject("end_time", LocalTime.class))).list();
	}

	void deleteShifts(long barberId) {
		jdbc.sql("DELETE FROM working_hours WHERE barber_id = :id").param("id", barberId).update();
	}

	void insertShift(long barberId, int weekday, LocalTime start, LocalTime end) {
		jdbc.sql("""
				INSERT INTO working_hours (barber_id, weekday, start_time, end_time)
				VALUES (:barber, :weekday, :start, :end)
				""")
				.param("barber", barberId)
				.param("weekday", weekday)
				.param("start", start)
				.param("end", end)
				.update();
	}

	private static Barber barber(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
		return new Barber(rs.getLong("id"), rs.getLong("staff_user_id"), rs.getString("display_name"),
				rs.getString("email"), rs.getBoolean("active"));
	}

}
