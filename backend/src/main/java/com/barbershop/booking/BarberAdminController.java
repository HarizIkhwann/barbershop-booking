package com.barbershop.booking;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.barbershop.booking.BarberAdminService.Day;
import com.barbershop.booking.BarberAdminService.Listed;
import com.barbershop.booking.BarberAdminService.Span;
import com.barbershop.booking.TimeOffRepository.Clash;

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
class BarberAdminController {

	private static final DateTimeFormatter HOUR_MINUTE = DateTimeFormatter.ofPattern("HH:mm");

	record SpanView(String start, String end) {
	}

	record DayView(int weekday, List<SpanView> shifts) {
	}

	record BarberView(long id, String displayName, String email, boolean active, List<DayView> days) {
	}

	record NewBarber(@NotNull String displayName, @NotNull String email, @NotNull String password) {
	}

	record ChangedBarber(@NotNull String displayName, @NotNull String email, @NotNull Boolean active,
			String newPassword) {
	}

	record SpanRequest(LocalTime start, LocalTime end) {
	}

	record DayRequest(int weekday, List<SpanRequest> shifts) {
	}

	record HoursRequest(@NotNull List<DayRequest> days) {
	}

	private final BarberAdminService barbers;

	BarberAdminController(BarberAdminService barbers) {
		this.barbers = barbers;
	}

	@GetMapping("/api/admin/barbers")
	List<BarberView> list() {
		return barbers.list().stream().map(BarberAdminController::view).toList();
	}

	@PostMapping("/api/admin/barbers")
	@ResponseStatus(HttpStatus.CREATED)
	BarberView add(@Valid @RequestBody NewBarber request) {
		return view(barbers.add(request.displayName(), request.email(), request.password()));
	}

	@PutMapping("/api/admin/barbers/{id}")
	BarberView change(@PathVariable long id, @Valid @RequestBody ChangedBarber request) {
		return view(barbers.change(id, request.displayName(), request.email(), request.active(), request.newPassword()));
	}

	@PutMapping("/api/admin/barbers/{id}/hours")
	BarberView hours(@PathVariable long id, @Valid @RequestBody HoursRequest request) {
		List<Day> days = request.days()
			.stream()
			.map(day -> new Day(day.weekday(), day.shifts() == null ? List.of()
					: day.shifts().stream().map(span -> new Span(span.start(), span.end())).toList()))
			.toList();
		return view(barbers.setHours(id, days));
	}

	@ExceptionHandler(BarberAdminService.Refused.class)
	@ResponseStatus(HttpStatus.CONFLICT)
	Map<String, String> refused(BarberAdminService.Refused refusal) {
		return Map.of("code", refusal.code());
	}

	@ExceptionHandler(TimeOffService.BookingsInside.class)
	@ResponseStatus(HttpStatus.CONFLICT)
	Map<String, Object> bookingsInside(TimeOffService.BookingsInside clash) {
		return Map.of("code", "bookings_inside", "bookings", clash.clashes().stream().map(BarberAdminController::view).toList());
	}

	private static Map<String, Object> view(Clash clash) {
		return Map.of("id", clash.id(), "status", clash.status(), "startsAt", clash.startsAt(), "endsAt", clash.endsAt(),
				"serviceName", clash.serviceName(), "customerName", clash.customerName(), "phone", clash.phone());
	}

	private static BarberView view(Listed listed) {
		List<DayView> days = new ArrayList<>();
		for (int weekday = 1; weekday <= 7; weekday++) {
			days.add(new DayView(weekday, listed.week()
				.getOrDefault(weekday, List.of())
				.stream()
				.map(span -> new SpanView(span.start().format(HOUR_MINUTE), span.end().format(HOUR_MINUTE)))
				.toList()));
		}
		return new BarberView(listed.barber().id(), listed.barber().displayName(), listed.barber().email(),
				listed.barber().active(), days);
	}

}
