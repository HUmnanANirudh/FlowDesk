package com.flowdesk.main.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Fixed-window rate limit for {@code POST /api/auth/**} per client IP — stops password spraying
 * and tenant-registration spam before any password hashing happens.
 *
 * <p>State is in memory, so with several instances each enforces the limit on its own; put a
 * shared limiter (gateway / Redis) in front for a strict global limit. The client IP is
 * {@code request.getRemoteAddr()}: behind a reverse proxy, set
 * {@code server.forward-headers-strategy=native} so it sees the real client — but only if the
 * proxy is trusted, otherwise callers could spoof {@code X-Forwarded-For} to evade the limit.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class AuthRateLimitFilter extends OncePerRequestFilter {

    private static final Duration WINDOW = Duration.ofMinutes(1);
    private static final int MAX_TRACKED_CLIENTS = 10_000;

    private record Window(Instant start, int count) {
    }

    private final int limit;
    private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();

    public AuthRateLimitFilter(SecurityProperties props) {
        this.limit = props.authRequestsPerMinute();
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return limit <= 0 || !"POST".equals(request.getMethod())
                || !request.getRequestURI().startsWith("/api/auth/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        Instant now = Instant.now();
        if (windows.size() > MAX_TRACKED_CLIENTS) {
            windows.values().removeIf(w -> w.start().plus(WINDOW).isBefore(now));
        }
        Window w = windows.merge(request.getRemoteAddr(), new Window(now, 1), (old, fresh) ->
                old.start().plus(WINDOW).isBefore(now) ? fresh : new Window(old.start(), old.count() + 1));

        if (w.count() > limit) {
            long retryAfter = Math.max(1, Duration.between(now, w.start().plus(WINDOW)).toSeconds() + 1);
            response.setStatus(429);
            response.setHeader("Retry-After", Long.toString(retryAfter));
            response.setContentType("application/problem+json");
            response.getWriter().write("{\"status\":429,\"title\":\"Too Many Requests\","
                    + "\"detail\":\"Too many requests. Try again in " + retryAfter + " seconds.\"}");
            return;
        }
        chain.doFilter(request, response);
    }
}
