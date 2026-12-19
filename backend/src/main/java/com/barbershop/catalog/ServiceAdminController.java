package com.barbershop.catalog;

import java.util.List;
import java.util.Map;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Everything here needs the owner's login (see SecurityConfig). */
@RestController
class ServiceAdminController {

	record ServiceView(long id, String name, int durationMin, int priceSen, boolean active) {
	}

	record NewService(@NotNull String name, @NotNull Integer durationMin, @NotNull Integer priceSen) {
	}

	record ChangedService(@NotNull String name, @NotNull Integer durationMin, @NotNull Integer priceSen,
			@NotNull Boolean active) {
	}

	private final ServiceAdminService services;

	ServiceAdminController(ServiceAdminService services) {
		this.services = services;
	}

	@GetMapping("/api/admin/services")
	List<ServiceView> list() {
		return services.list().stream().map(ServiceAdminController::view).toList();
	}

	@PostMapping("/api/admin/services")
	@ResponseStatus(HttpStatus.CREATED)
	ServiceView add(@Valid @RequestBody NewService request) {
		return view(services.add(request.name(), request.durationMin(), request.priceSen()));
	}

	@PutMapping("/api/admin/services/{id}")
	ServiceView change(@PathVariable long id, @Valid @RequestBody ChangedService request) {
		return view(services.change(id, request.name(), request.durationMin(), request.priceSen(), request.active()));
	}

	@ExceptionHandler(ServiceAdminService.Refused.class)
	@ResponseStatus(HttpStatus.CONFLICT)
	Map<String, String> refused(ServiceAdminService.Refused refusal) {
		return Map.of("code", refusal.code());
	}

	private static ServiceView view(ShopService service) {
		return new ServiceView(service.getId(), service.getName(), service.getDurationMin(), service.getPriceSen(),
				service.isActive());
	}

}
