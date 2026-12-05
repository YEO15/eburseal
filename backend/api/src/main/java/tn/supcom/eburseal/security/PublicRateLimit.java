package tn.supcom.eburseal.security;

import jakarta.enterprise.context.ApplicationScoped;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Task 21: a sliding-window limit per client on public, unauthenticated routes (registry of a
 * diploma, opened from its QR code). A person scans a few codes; a script scans thousands.
 * Memory is bounded as in LoginThrottle: past MAX_ENTRIES clients, the counters are dropped.
 */
@ApplicationScoped
public class PublicRateLimit {

    static final int MAX_PER_CLIENT = 30;
    static final Duration WINDOW = Duration.ofMinutes(5);
    static final int MAX_ENTRIES = 10_000;

    private final Map<String, Deque<Instant>> calls = new ConcurrentHashMap<>();
    private final Clock clock;

    public PublicRateLimit() {
        this(Clock.systemUTC());
    }

    PublicRateLimit(Clock clock) {
        this.clock = clock;
    }

    /** Counts this call; false if the client went over the limit (the call must be refused). */
    public boolean allow(String client) {
        if (calls.size() > MAX_ENTRIES) {
            calls.clear();
        }
        Deque<Instant> times = calls.computeIfAbsent(client == null ? "unknown" : client, k -> new ArrayDeque<>());
        synchronized (times) {
            Instant now = clock.instant();
            Instant limit = now.minus(WINDOW);
            while (!times.isEmpty() && times.peekFirst().isBefore(limit)) {
                times.removeFirst();
            }
            if (times.size() >= MAX_PER_CLIENT) {
                return false;
            }
            times.addLast(now);
            return true;
        }
    }

    public Duration retryAfter() {
        return WINDOW;
    }
}
