package tn.supcom.eburseal.security;

import jakarta.enterprise.context.ApplicationScoped;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Task 21: a sliding-window limit per client on public, unauthenticated routes (registry of a
 * diploma, opened from its QR code). A person scans a few codes; a script scans thousands.
 *
 * <p>Built so that it cannot be emptied from outside:
 * <ul>
 *   <li>an IPv6 client is counted by its /64 network (what one subscriber receives): changing the
 *       last 64 bits, which costs nothing, does not give a new budget;</li>
 *   <li>memory is bounded ({@value #MAX_ENTRIES} clients), and when it is full only clients with
 *       nothing left in the window, then the quietest ones, are forgotten. A client close to its
 *       limit is never forgotten: flooding the table with new addresses cannot reset it.</li>
 * </ul>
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
    public boolean allow(String address) {
        String client = key(address);
        Instant now = clock.instant();
        if (calls.size() >= MAX_ENTRIES && !calls.containsKey(client)) {
            makeRoom(now);
        }
        Deque<Instant> times = calls.computeIfAbsent(client, k -> new ArrayDeque<>());
        synchronized (times) {
            prune(times, now);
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

    int tracked() {
        return calls.size();
    }

    /** IPv4: the address. IPv6: its first 64 bits (the subscriber's network). */
    static String key(String address) {
        if (address == null || address.isBlank()) {
            return "unknown";
        }
        if (!address.contains(":")) {
            return address;
        }
        String[] groups = expand(address);
        return groups == null ? address : String.join(":", groups[0], groups[1], groups[2], groups[3]) + "::/64";
    }

    /** The 8 groups of an IPv6 address ("::" expanded, zone removed), or null if malformed. */
    private static String[] expand(String address) {
        String plain = address.replaceAll("%.*$", "").replace("[", "").replace("]", "").toLowerCase();
        int gap = plain.indexOf("::");
        String[] head = (gap < 0 ? plain : plain.substring(0, gap)).split(":", -1);
        String[] tail = gap < 0 ? new String[0] : plain.substring(gap + 2).split(":", -1);
        if (gap >= 0 && head.length == 1 && head[0].isEmpty()) {
            head = new String[0];
        }
        if (gap >= 0 && tail.length == 1 && tail[0].isEmpty()) {
            tail = new String[0];
        }
        int missing = 8 - head.length - tail.length;
        if ((gap < 0 && head.length != 8) || missing < 0) {
            return null;
        }
        String[] groups = new String[8];
        for (int i = 0; i < 8; i++) {
            String g = i < head.length ? head[i] : i < head.length + missing ? "0" : tail[i - head.length - missing];
            if (!g.matches("[0-9a-f]{1,4}")) {
                return null;
            }
            groups[i] = Integer.toHexString(Integer.parseInt(g, 16));
        }
        return groups;
    }

    /** Forgets clients with nothing left in the window; if that is not enough, the quietest ones. */
    private void makeRoom(Instant now) {
        int quiet = 0;
        while (calls.size() >= MAX_ENTRIES && quiet < MAX_PER_CLIENT / 2) {
            for (Iterator<Map.Entry<String, Deque<Instant>>> it = calls.entrySet().iterator(); it.hasNext(); ) {
                Deque<Instant> times = it.next().getValue();
                synchronized (times) {
                    prune(times, now);
                    if (times.size() <= quiet) {
                        it.remove();
                    }
                }
            }
            quiet++;
        }
    }

    private static void prune(Deque<Instant> times, Instant now) {
        Instant limit = now.minus(WINDOW);
        while (!times.isEmpty() && times.peekFirst().isBefore(limit)) {
            times.removeFirst();
        }
    }
}
