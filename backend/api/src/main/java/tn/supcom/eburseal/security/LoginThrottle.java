package tn.supcom.eburseal.security;

import jakarta.enterprise.context.ApplicationScoped;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.Deque;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Slows down password guessing: at most {@value #MAX_FAILURES_PER_LOGIN} failed logins per
 * account name and {@value #MAX_FAILURES_PER_CLIENT} per client in a sliding window.
 *
 * <p>The limit applies to any login string, existing or not, so that it does not reveal
 * which accounts exist. It cannot be emptied from outside (same rules as {@link PublicRateLimit}):
 * <ul>
 *   <li>the account name is counted in lower case: "Alice" and "ALICE" share one budget;</li>
 *   <li>an IPv6 client is counted by its /64 network: changing the last 64 bits, which costs
 *       nothing, does not give a new budget;</li>
 *   <li>memory is bounded: each key keeps at most its own limit of dates, and past
 *       {@value #MAX_ENTRIES} keys only keys with nothing left in the window, then the quietest
 *       ones, are forgotten. A blocked account or client is forgotten last, and only when the
 *       table is full of blocked keys (then the one blocked the longest ago, whose block ends
 *       first). Flooding the table with random names can no longer unblock an attacked account:
 *       before this rule, the whole table was cleared past {@value #MAX_ENTRIES} keys.</li>
 * </ul>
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
        Instant now = clock.instant();
        return count(loginKey(login), now) >= MAX_FAILURES_PER_LOGIN
                || count(clientKey(client), now) >= MAX_FAILURES_PER_CLIENT;
    }

    public void recordFailure(String login, String client) {
        Instant now = clock.instant();
        add(loginKey(login), MAX_FAILURES_PER_LOGIN, now);
        add(clientKey(client), MAX_FAILURES_PER_CLIENT, now);
    }

    /** A successful login clears the counter of the account (not of the client). */
    public void recordSuccess(String login) {
        failures.remove(loginKey(login));
    }

    public Duration retryAfter() {
        return WINDOW;
    }

    int tracked() {
        return failures.size();
    }

    static String loginKey(String login) {
        return "l:" + (login == null ? "" : login.toLowerCase(Locale.ROOT));
    }

    static String clientKey(String client) {
        return "c:" + PublicRateLimit.key(client);
    }

    private static int limitOf(String key) {
        return key.startsWith("l:") ? MAX_FAILURES_PER_LOGIN : MAX_FAILURES_PER_CLIENT;
    }

    private int count(String key, Instant now) {
        Deque<Instant> times = failures.get(key);
        if (times == null) {
            return 0;
        }
        synchronized (times) {
            prune(times, now);
            return times.size();
        }
    }

    private void add(String key, int limit, Instant now) {
        if (failures.size() >= MAX_ENTRIES && !failures.containsKey(key)) {
            makeRoom(now);
        }
        Deque<Instant> times = failures.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (times) {
            prune(times, now);
            times.addLast(now);
            while (times.size() > limit) {       // more dates than the limit tell nothing more
                times.removeFirst();
            }
        }
    }

    /**
     * Frees at least one place: first the keys with nothing left in the window, then the quietest
     * keys under their limit, and only if every key is blocked, the one blocked the longest ago.
     */
    private synchronized void makeRoom(Instant now) {
        for (int quiet = 0; quiet < MAX_FAILURES_PER_LOGIN && failures.size() >= MAX_ENTRIES; quiet++) {
            for (Iterator<Map.Entry<String, Deque<Instant>>> it = failures.entrySet().iterator(); it.hasNext(); ) {
                Map.Entry<String, Deque<Instant>> entry = it.next();
                Deque<Instant> times = entry.getValue();
                synchronized (times) {
                    prune(times, now);
                    if (times.size() <= quiet && times.size() < limitOf(entry.getKey())) {
                        it.remove();
                    }
                }
            }
        }
        while (failures.size() >= MAX_ENTRIES) {
            failures.entrySet().stream()
                    .min(Comparator.<Map.Entry<String, Deque<Instant>>, Boolean>comparing(entry -> blocked(entry))
                            .thenComparing(entry -> newest(entry.getValue())))
                    .ifPresent(entry -> failures.remove(entry.getKey()));
        }
    }

    private static boolean blocked(Map.Entry<String, Deque<Instant>> entry) {
        Deque<Instant> times = entry.getValue();
        synchronized (times) {
            return times.size() >= limitOf(entry.getKey());
        }
    }

    private static Instant newest(Deque<Instant> times) {
        synchronized (times) {
            return times.isEmpty() ? Instant.MIN : times.peekLast();
        }
    }

    private static void prune(Deque<Instant> times, Instant now) {
        Instant limit = now.minus(WINDOW);
        while (!times.isEmpty() && times.peekFirst().isBefore(limit)) {
            times.removeFirst();
        }
    }
}
