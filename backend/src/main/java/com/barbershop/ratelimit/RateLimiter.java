package com.barbershop.ratelimit;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Counts recent requests per key. Kept in memory: the site runs as one instance, and losing the counts on a
 * restart is acceptable.
 */
@Component
public class RateLimiter {

	private record Window(Deque<Instant> requests, Instant forgetAt) {
	}

	private final Map<String, Window> windows = new ConcurrentHashMap<>();

	private final Clock clock;

	RateLimiter(Clock clock) {
		this.clock = clock;
	}

	/** Records the request and returns 0, or returns how many seconds to wait. Refused requests do not count. */
	long secondsToWait(String key, int limit, Duration period) {
		Instant now = clock.instant();
		AtomicLong wait = new AtomicLong();
		windows.compute(key, (k, window) -> {
			Deque<Instant> requests = window == null ? new ArrayDeque<>() : window.requests();
			while (!requests.isEmpty() && !requests.peekFirst().plus(period).isAfter(now)) {
				requests.removeFirst();
			}
			if (requests.size() < limit) {
				requests.addLast(now);
			}
			else {
				long millis = Duration.between(now, requests.peekFirst().plus(period)).toMillis();
				wait.set(Math.max(1, (millis + 999) / 1000));
			}
			return new Window(requests, requests.peekLast().plus(period));
		});
		return wait.get();
	}

	@Scheduled(fixedDelayString = "PT5M")
	void forgetOldKeys() {
		Instant now = clock.instant();
		windows.values().removeIf(window -> !window.forgetAt().isAfter(now));
	}

	int size() {
		return windows.size();
	}

	/** For tests, which all send from one address. */
	public void reset() {
		windows.clear();
	}

}
