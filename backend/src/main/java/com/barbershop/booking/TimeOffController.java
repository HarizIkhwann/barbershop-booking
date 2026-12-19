package com.barbershop.booking;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

import com.barbershop.booking.TimeOffRepository.Clash;
import com.barbershop.booking.TimeOffRepository.Entry;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Everything here needs the owner's login (see SecurityConfig). */
@RestController
class TimeOffController {

	record TimeOff(long id, long barberId, String barberName, OffsetDateTime startsAt, OffsetDateTime endsAt,
			boolean allDay, String reason) {
	}

	record NewTimeOff(@NotNull Long barberId, @NotNull LocalDate fromDate, @NotNull LocalDate toDate,
			LocalTime startTime, LocalTime endTime, @Size(max = 400) String reason) {
	}

	record ClashView(long id, String status, OffsetDateTime startsAt, OffsetDateTime endsAt, String serviceName,
			String customerName, String phone) {
	}

	private final TimeOffService timeOff;

	TimeOffController(TimeOffService timeOff) {
		this.timeOff = timeOff;
	}

	@GetMapping("/api/admin/time-off")
	List<TimeOff> list(@RequestParam(required = false) Long barberId) {
		return timeOff.upcoming(barberId).stream().map(this::view).toList();
	}

	@PostMapping("/api/admin/time-off")
	@ResponseStatus(HttpStatus.CREATED)
	TimeOff add(@Valid @RequestBody NewTimeOff request) {
		return view(timeOff.add(request.barberId(), request.fromDate(), request.toDate(), request.startTime(),
				request.endTime(), request.reason()));
	}

	@DeleteMapping("/api/admin/time-off/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void remove(@PathVariable long id) {
		timeOff.remove(id);
	}

	@ExceptionHandler(TimeOffService.Refused.class)
	@ResponseStatus(HttpStatus.CONFLICT)
	Map<String, String> refused(TimeOffService.Refused refusal) {
		return Map.of("code", refusal.code());
	}

	@ExceptionHandler(TimeOffService.BookingsInside.class)
	@ResponseStatus(HttpStatus.CONFLICT)
	Map<String, Object> bookingsInside(TimeOffService.BookingsInside clash) {
		return Map.of("code", "bookings_inside", "bookings", clash.clashes().stream().map(this::view).toList());
	}

	private TimeOff view(Entry entry) {
		return new TimeOff(entry.id(), entry.barberId(), entry.barberName(), entry.startsAt(), entry.endsAt(),
				timeOff.allDay(entry), entry.reason());
	}

	private ClashView view(Clash clash) {
		return new ClashView(clash.id(), clash.status(), clash.startsAt(), clash.endsAt(), clash.serviceName(),
				clash.customerName(), clash.phone());
	}

}
