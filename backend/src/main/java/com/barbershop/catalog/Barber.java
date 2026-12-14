package com.barbershop.catalog;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;

@Entity
class Barber {

	@Id
	private Long id;

	private String displayName;

	private boolean active;

	protected Barber() {
	}

	Long getId() {
		return id;
	}

	String getDisplayName() {
		return displayName;
	}

}
