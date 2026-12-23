package com.barbershop.payment;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

import com.barbershop.payment.RefundRepository.Row;
import com.barbershop.staff.StaffPrincipal;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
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
class RefundController {

	record Refund(long paymentId, long bookingId, int amountSen, String status, String sessionId,
			OffsetDateTime paidAt, OffsetDateTime refundedAt, String refundedBy, String note, String customerName,
			String phone, String email, String serviceName, String barberName, OffsetDateTime startsAt) {
	}

	record Refunds(int due, List<Refund> refunds) {
	}

	record RecordRequest(String note) {
	}

	private final RefundService refunds;

	RefundController(RefundService refunds) {
		this.refunds = refunds;
	}

	/** Payments waiting for a refund, or with {@code status=done} the ones already refunded. */
	@GetMapping("/api/admin/refunds")
	Refunds list(@RequestParam(defaultValue = "due") String status) {
		if (!status.equals("due") && !status.equals("done")) {
			throw new org.springframework.web.server.ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown status");
		}
		List<Refund> rows = refunds.list(status.equals("due")).stream().map(RefundController::view).toList();
		return new Refunds(status.equals("due") ? rows.size() : refunds.countDue(), rows);
	}

	@PostMapping("/api/admin/refunds/{paymentId}/record")
	Refund record(@AuthenticationPrincipal StaffPrincipal owner, @PathVariable long paymentId,
			@RequestBody(required = false) RecordRequest request) {
		return view(refunds.record(paymentId, owner.email(), request == null ? null : request.note()));
	}

	@ExceptionHandler(RefundService.NotDue.class)
	@ResponseStatus(HttpStatus.UNPROCESSABLE_CONTENT)
	Map<String, String> notDue() {
		return Map.of("code", "not_due");
	}

	private static Refund view(Row row) {
		return new Refund(row.paymentId(), row.bookingId(), row.amountSen(), row.status(), row.sessionId(),
				row.paidAt(), row.refundedAt(), row.refundedBy(), row.note(), row.customerName(), row.phone(),
				row.email(), row.serviceName(), row.barberName(), row.startsAt());
	}

}
