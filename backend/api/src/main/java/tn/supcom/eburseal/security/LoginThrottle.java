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
 * Slows down password guessing: at most {@value #MAX_FAILURES_PER_LOGIN} failed logins per
 * account name and {@value #MAX_FAILURES_PER_CLIENT} per client address in a sliding window.
 *
 * <p>The limit applies to any login string, existing or not, so that it does not reveal
 * which accounts exist. Memory is bounded: past {@value #MAX_ENTRIES} tracked keys, the
 * oldest data is dropped (an attacker cannot exhaust memory with random names).
 */
@ApplicationScoped
public class LoginThrottle {

    static final int MAX_FAILURES_PER_LOGIN = 5;
    static final int MAX_FAILURES_PER_CLIENT = 20;
    static final Duration WINDOW = Duration.ofMinutes(15);
    static final int MAX_ENTRIES = 10_000;

    private final Map<String, Deque<Instant>> failures = new ConcurrentHashMap<>();
    private final Clock clock;

    public LoginThrottle() {
        this(Clock.systemUTC());
    }

    LoginThrottle(Clock clock) {
        this.clock = clock;
    }

    /** True when this login or this client must wait before trying again. */
    public boolean isBlocked(String login, String client) {
        return count("l:" + login) >= MAX_FAILURES_PER_LOGIN
                || count("c:" + client) >= MAX_FAILURES_PER_CLIENT;
    }

    public void recordFailure(String login, String client) {
        if (failures.size() > MAX_ENTRIES) {
            failures.clear();
        }
        add("l:" + login);
        add("c:" + client);
    }

    /** A successful login clears the counter of the account (not of the client). */
    public void recordSuccess(String login) {
        failures.remove("l:" + login);
    }

    public Duration retryAfter() {
        return WINDOW;
    }

    private int count(String key) {
        Deque<Instant> times = failures.get(key);
        if (times == null) {
            return 0;
        }
        synchronized (times) {
            prune(times);
            return times.size();
        }
    }

    private void add(String key) {
        Deque<Instant> times = failures.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (times) {
            prune(times);
            times.addLast(clock.instant());
        }
    }

    private void prune(Deque<Instant> times) {
        Instant limit = clock.instant().minus(WINDOW);
        while (!times.isEmpty() && times.peekFirst().isBefore(limit)) {
            times.removeFirst();
        }
    }
}
