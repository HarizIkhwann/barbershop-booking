package com.barbershop.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

class RateLimiterTest {

	private static final Duration TEN_MINUTES = Duration.ofMinutes(10);

	private Instant now = Instant.parse("2027-01-04T01:00:00Z");

	private final RateLimiter limiter = new RateLimiter(new Clock() {
		@Override
		public ZoneId getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(ZoneId zone) {
			return this;
		}

		@Override
		public Instant instant() {
			return now;
		}
	});

	@Test
	void refusesTheSixthRequestUntilTheFirstIsTenMinutesOld() {
		for (int i = 0; i < 5; i++) {
			assertThat(ask("a")).isZero();
		}
		assertThat(ask("a")).isEqualTo(600);

		now = now.plus(Duration.ofMinutes(9));
		assertThat(ask("a")).isEqualTo(60);

		now = now.plus(Duration.ofMinutes(1));
		assertThat(ask("a")).isZero();
	}

	@Test
	void countsEachKeyOnItsOwnAndForgetsOldOnes() {
		for (int i = 0; i < 6; i++) {
			ask("a");
		}
		assertThat(ask("b")).isZero();

		now = now.plus(TEN_MINUTES);
		limiter.forgetOldKeys();
		assertThat(limiter.size()).isZero();
	}

	private long ask(String key) {
		return limiter.secondsToWait(key, 5, TEN_MINUTES);
	}

}
