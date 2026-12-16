package com.barbershop.ratelimit;

import java.io.IOException;
import java.time.Duration;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.UrlPathHelper;

/**
 * Limits how often one visitor can create bookings, look them up and try to log in. A filter, so that bad input
 * counts too. It runs before Spring Security, which answers login requests itself.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
class RateLimitFilter extends OncePerRequestFilter {

	private record Rule(String name, int limit, Duration period) {
	}

	private static final Rule BOOKING = new Rule("booking", 5, Duration.ofMinutes(10));

	private static final Rule MANAGE = new Rule("manage", 30, Duration.ofMinutes(1));

	private static final Rule LOGIN = new Rule("login", 10, Duration.ofMinutes(10));

	/** The page Stripe returns to asks up to 15 times. */
	private static final Rule STATUS = new Rule("status", 60, Duration.ofMinutes(1));

	private final RateLimiter limiter;

	RateLimitFilter(RateLimiter limiter) {
		this.limiter = limiter;
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		Rule rule = ruleFor(request);
		long wait = rule == null ? 0
				: limiter.secondsToWait(rule.name() + " " + address(request), rule.limit(), rule.period());
		if (wait == 0) {
			chain.doFilter(request, response);
			return;
		}
		response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
		response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(wait));
		response.setContentType(MediaType.APPLICATION_JSON_VALUE);
		response.getWriter().write("{\"code\":\"rate_limited\"}");
	}

	private static Rule ruleFor(HttpServletRequest request) {
		// The decoded path, as the controllers see it, so an escaped letter does not slip past.
		String path = UrlPathHelper.defaultInstance.getPathWithinApplication(request);
		if (path.equals("/api/bookings") && request.getMethod().equals("POST")) {
			return BOOKING;
		}
		if (path.equals("/api/staff/login") && request.getMethod().equals("POST")) {
			return LOGIN;
		}
		if (path.equals("/api/bookings/status")) {
			return STATUS;
		}
		return path.startsWith("/api/manage/") ? MANAGE : null;
	}

	/**
	 * The live site is behind Cloudflare, which sets this header itself. X-Forwarded-For is not used because
	 * the visitor can write into it. On a host without Cloudflare, this header could be faked.
	 */
	private static String address(HttpServletRequest request) {
		String address = request.getHeader("CF-Connecting-IP");
		return address != null ? address : request.getRemoteAddr();
	}

}
