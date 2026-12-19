package com.barbershop.payment;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.util.HexFormat;
import java.util.List;

import com.barbershop.booking.Masking;
import com.barbershop.payment.RefundRepository.Row;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/** The owner's list of deposits to give back, and the record that it was done. */
@Service
class RefundService {

	static final int LIMIT = 200;

	static final int MAX_NOTE = 200;

	/** The payment is not waiting for a refund. */
	static class NotDue extends RuntimeException {
	}

	private static final SecureRandom RANDOM = new SecureRandom();

	private final RefundRepository repository;

	private final TransactionTemplate transaction;

	private final Clock clock;

	private final boolean demo;

	RefundService(RefundRepository repository, TransactionTemplate transaction, Clock clock,
			@Value("${app.demo}") boolean demo) {
		this.repository = repository;
		this.transaction = transaction;
		this.clock = clock;
		this.demo = demo;
	}

	List<Row> list(boolean due) {
		if (demo && due) {
			addSampleIfNoneDue();
		}
		return repository.list(due, LIMIT).stream().map(this::shown).toList();
	}

	int countDue() {
		return repository.countDue();
	}

	/** Records a refund made in the Stripe dashboard. Recording it again changes nothing. */
	Row record(long paymentId, String by, String note) {
		String text = note == null || note.isBlank() ? null : note.strip();
		if (text != null && text.length() > MAX_NOTE) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The note is too long");
		}
		Row row = repository.find(paymentId)
			.orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No such payment"));
		if (!repository.record(paymentId, by, text, OffsetDateTime.now(clock)) && !row.status().equals("REFUNDED")) {
			throw new NotDue();
		}
		return shown(repository.find(paymentId).orElseThrow());
	}

	/** So the demo always has a late payment to practise on. In the past, so no bookable time is used. */
	private void addSampleIfNoneDue() {
		transaction.executeWithoutResult(status -> {
			repository.lockSample();
			if (repository.countDue() > 0) {
				return;
			}
			OffsetDateTime now = OffsetDateTime.now(clock);
			OffsetDateTime yesterday = now.toLocalDate()
				.minusDays(1)
				.atTime(LocalTime.of(11, 0))
				.atZone(clock.getZone())
				.toOffsetDateTime();
			byte[] bytes = new byte[16];
			RANDOM.nextBytes(bytes);
			String id = HexFormat.of().formatHex(bytes);
			repository.insertSample(yesterday, id, "cs_demo_" + id, now);
		});
	}

	/** Shop time, and on the demo without the details that would identify a customer. */
	private Row shown(Row row) {
		var zone = clock.getZone();
		return new Row(row.paymentId(), row.bookingId(), row.amountSen(), row.status(), row.sessionId(),
				shop(row.paidAt(), zone), shop(row.refundedAt(), zone), row.refundedBy(), row.note(),
				demo ? Masking.shortName(row.customerName()) : row.customerName(),
				demo ? Masking.lastDigits(row.phone()) : row.phone(), demo ? null : row.email(), row.serviceName(),
				row.barberName(), shop(row.startsAt(), zone));
	}

	private static OffsetDateTime shop(OffsetDateTime time, java.time.ZoneId zone) {
		return time == null ? null : time.atZoneSameInstant(zone).toOffsetDateTime();
	}

}
