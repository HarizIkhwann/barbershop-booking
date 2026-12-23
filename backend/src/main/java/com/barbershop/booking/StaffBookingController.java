package com.barbershop.booking;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

import com.barbershop.booking.BookingRepository.Visit;
import com.barbershop.staff.StaffPrincipal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Everything here needs a barber's login, except the demo hint. */
@RestController
class StaffBookingController {

	record Me(String name, String role) {
	}

	record DemoLogin(String email, String password, String ownerEmail) {
	}

	record VisitView(long id, String status, OffsetDateTime startsAt, OffsetDateTime endsAt, String serviceName,
			String customerName, String phone, String email, List<String> actions) {
	}

	record Day(LocalDate date, LocalDate today, List<VisitView> bookings) {
	}

	record CloseRequest(@NotBlank String status) {
	}

	private final StaffBookingService visits;

	private final boolean demo;

	private final DemoLogin demoLogin;

	StaffBookingController(StaffBookingService visits, @Value("${app.demo}") boolean demo,
			@Value("${app.demo-login.email:}") String email, @Value("${app.demo-login.password:}") String password,
			@Value("${app.demo-login.owner-email:}") String ownerEmail) {
		this.visits = visits;
		this.demo = demo;
		this.demoLogin = new DemoLogin(email, password, ownerEmail);
	}

	/** The login to show on the page. Only the demo has one. */
	@GetMapping("/api/staff/demo")
	ResponseEntity<DemoLogin> demoLogin() {
		return demo && !demoLogin.password().isBlank() ? ResponseEntity.ok(demoLogin)
				: ResponseEntity.noContent().build();
	}

	@GetMapping("/api/staff/me")
	Me me(@AuthenticationPrincipal StaffPrincipal staff) {
		return new Me(staff.name(), staff.isOwner() ? "owner" : "barber");
	}

	@GetMapping("/api/staff/bookings")
	Day day(@AuthenticationPrincipal StaffPrincipal barber,
			@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
		LocalDate shown = date == null ? visits.today() : date;
		return new Day(shown, visits.today(), visits.day(barber.barberId(), shown).stream().map(this::view).toList());
	}

	@PostMapping("/api/staff/bookings/{id}/close")
	VisitView close(@AuthenticationPrincipal StaffPrincipal barber, @PathVariable long id,
			@Valid @RequestBody CloseRequest request) {
		return view(visits.close(barber.barberId(), id, request.status()));
	}

	@ExceptionHandler(StaffBookingService.Refused.class)
	@ResponseStatus(HttpStatus.UNPROCESSABLE_CONTENT)
	Map<String, String> refused(StaffBookingService.Refused refusal) {
		return Map.of("code", refusal.code());
	}

	private VisitView view(Visit visit) {
		return new VisitView(visit.id(), visit.status(), visit.startsAt(), visit.endsAt(), visit.serviceName(),
				visit.customerName(), visit.phone(), visit.email(), visits.actions(visit));
	}

}
