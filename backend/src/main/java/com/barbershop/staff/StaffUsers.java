package com.barbershop.staff;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Component;

/** Finds who is logging in: an active barber, or the owner. */
@Component
class StaffUsers implements UserDetailsService {

	private final JdbcClient jdbc;

	StaffUsers(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public UserDetails loadUserByUsername(String email) {
		return jdbc.sql("""
				SELECT u.role, b.id AS barber_id, COALESCE(b.display_name, 'Owner') AS name, u.email, u.password_hash
				FROM staff_user u LEFT JOIN barber b ON b.staff_user_id = u.id
				WHERE lower(u.email) = lower(:email)
				  AND ((u.role = 'BARBER' AND b.active) OR u.role = 'ADMIN')
				""")
				.param("email", email.strip())
				.query((rs, i) -> new StaffPrincipal(rs.getObject("barber_id", Long.class),
						rs.getString("role"), rs.getString("name"), rs.getString("email"),
						rs.getString("password_hash")))
				.optional()
				.orElseThrow(() -> new UsernameNotFoundException("No such staff member"));
	}

}
