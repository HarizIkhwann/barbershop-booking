package com.barbershop.catalog;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** A row of the service table. Named to avoid clashing with Spring's {@code @Service}. */
@Entity
@Table(name = "service")
class ShopService {

	@Id
	private Long id;

	private String name;

	private int durationMin;

	private int priceSen;

	private boolean active;

	protected ShopService() {
	}

	Long getId() {
		return id;
	}

	String getName() {
		return name;
	}

	int getDurationMin() {
		return durationMin;
	}

	int getPriceSen() {
		return priceSen;
	}

}
