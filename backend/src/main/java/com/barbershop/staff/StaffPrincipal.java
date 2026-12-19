package com.barbershop.staff;

import java.util.Collection;
import java.util.List;

import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

/**
 * Whoever is logged in: a barber, or the owner. {@code role} is "BARBER" or "ADMIN". The owner is not a barber, so
 * {@code barberId} is null for them.
 */
public record StaffPrincipal(Long barberId, String role, String name, String email, String passwordHash)
		implements UserDetails {

	public boolean isOwner() {
		return role.equals("ADMIN");
	}

	@Override
	public Collection<? extends GrantedAuthority> getAuthorities() {
		return List.of(new SimpleGrantedAuthority("ROLE_" + role));
	}

	@Override
	public String getPassword() {
		return passwordHash;
	}

	@Override
	public String getUsername() {
		return email;
	}

}
