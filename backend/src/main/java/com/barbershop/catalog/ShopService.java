package com.barbershop.catalog;

import jakarta.persistence.Entity;
import jakarta.persistence.GenerationType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** A row of the service table. Named to avoid clashing with Spring's {@code @Service}. */
@Entity
@Table(name = "service")
class ShopService {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	private String name;

	private int durationMin;

	private int priceSen;

	private boolean active;

	protected ShopService() {
	}

	ShopService(String name, int durationMin, int priceSen) {
		this.name = name;
		this.durationMin = durationMin;
		this.priceSen = priceSen;
		this.active = true;
	}

	void change(String name, int durationMin, int priceSen, boolean active) {
		this.name = name;
		this.durationMin = durationMin;
		this.priceSen = priceSen;
		this.active = active;
	}

	boolean isActive() {
		return active;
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
