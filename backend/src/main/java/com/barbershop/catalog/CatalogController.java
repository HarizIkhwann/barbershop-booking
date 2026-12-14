package com.barbershop.catalog;

import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Public data for the booking form. */
@RestController
@RequestMapping("/api")
class CatalogController {

	record ServiceResponse(long id, String name, int durationMin, int priceSen) {
	}

	record BarberResponse(long id, String displayName) {
	}

	private final ShopServiceRepository services;

	private final BarberRepository barbers;

	CatalogController(ShopServiceRepository services, BarberRepository barbers) {
		this.services = services;
		this.barbers = barbers;
	}

	@GetMapping("/services")
	List<ServiceResponse> services() {
		return services.findByActiveTrueOrderById().stream()
				.map(s -> new ServiceResponse(s.getId(), s.getName(), s.getDurationMin(), s.getPriceSen()))
				.toList();
	}

	@GetMapping("/barbers")
	List<BarberResponse> barbers() {
		return barbers.findByActiveTrueOrderById().stream()
				.map(b -> new BarberResponse(b.getId(), b.getDisplayName()))
				.toList();
	}

}
