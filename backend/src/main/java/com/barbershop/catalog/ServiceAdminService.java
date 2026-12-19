package com.barbershop.catalog;

import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** The owner's services. Nothing is deleted, so bookings keep the service they were made for. */
@Service
class ServiceAdminService {

	static final int MAX_NAME = 60;

	static final int MIN_DURATION = 15;

	static final int MAX_DURATION = 240;

	/** The RM10 deposit is taken from the price, so a price cannot be lower. */
	static final int MIN_PRICE_SEN = 1000;

	static final int MAX_PRICE_SEN = 100_000;

	/** Why a change was refused, other than bad input. */
	static class Refused extends RuntimeException {

		private final String code;

		Refused(String code) {
			super(code);
			this.code = code;
		}

		String code() {
			return code;
		}

	}

	private final ShopServiceRepository services;

	private final boolean demo;

	private final int maxServices;

	ServiceAdminService(ShopServiceRepository services, @Value("${app.demo}") boolean demo,
			@Value("${app.limits.max-services}") int maxServices) {
		this.services = services;
		this.demo = demo;
		this.maxServices = maxServices;
	}

	@Transactional(readOnly = true)
	List<ShopService> list() {
		return services.findAllByOrderByActiveDescIdAsc();
	}

	@Transactional
	ShopService add(String name, int durationMin, int priceSen) {
		String clean = valid(name, durationMin, priceSen);
		if (services.count() >= maxServices) {
			throw new Refused("too_many");
		}
		if (services.existsByNameIgnoreCase(clean)) {
			throw new Refused("name_taken");
		}
		return services.save(new ShopService(clean, durationMin, priceSen));
	}

	@Transactional
	ShopService change(long id, String name, int durationMin, int priceSen, boolean active) {
		String clean = valid(name, durationMin, priceSen);
		ShopService service = services.findById(id)
			.orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No such service"));
		if (services.existsByNameIgnoreCaseAndIdNot(clean, id)) {
			throw new Refused("name_taken");
		}
		if (demo && service.isActive() && !active && services.countByActiveTrue() <= 1) {
			throw new Refused("last_active");
		}
		service.change(clean, durationMin, priceSen, active);
		return service;
	}

	private static String valid(String name, int durationMin, int priceSen) {
		String clean = name == null ? "" : name.strip();
		if (clean.isEmpty() || clean.length() > MAX_NAME) {
			throw bad("The name must be 1 to " + MAX_NAME + " characters");
		}
		if (durationMin < MIN_DURATION || durationMin > MAX_DURATION || durationMin % 15 != 0) {
			throw bad("The length must be " + MIN_DURATION + " to " + MAX_DURATION + " minutes, in steps of 15");
		}
		if (priceSen < MIN_PRICE_SEN || priceSen > MAX_PRICE_SEN) {
			throw bad("The price must be RM10 to RM1,000");
		}
		return clean;
	}

	private static ResponseStatusException bad(String message) {
		return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
	}

}
