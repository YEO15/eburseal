package tn.supcom.eburseal.ids;

import tn.supcom.eburseal.audit.AuditRecord;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Core of the intrusion detection, without CDI nor server (unit-testable): sliding-window
 * counters per detection point and key, and the list of blocked clients and accounts.
 *
 * <p>Memory is bounded whatever the attacker does (e.g. rotating addresses): at most
 * {@value #MAX_KEYS} counters and as many blocks, the oldest being dropped first. An alert
 * resets its counter: one alert per threshold crossing, not one per following request.
 * State lives in memory only: a restart forgets counters and blocks (stated limit).
 */
final class Detector {

    static final int MAX_KEYS = 10_000;

    /** An alert: which detection point fired, for which key ("c:..." client, "a:..." account). */
    record Alert(DetectionPoint point, String key) {
    }

    private final Map<String, Deque<Instant>> counters = lru();
    private final Map<String, Instant> blockedUntil = lru();

    private static <V> Map<String, V> lru() {
        return new LinkedHashMap<>(256, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, V> eldest) {
                return size() > MAX_KEYS;
            }
        };
    }

    /** Counts the event; returns the alerts it triggers (usually none). */
    synchronized List<Alert> observe(AuditRecord event, Instant now) {
        List<Alert> alerts = new ArrayList<>(1);
        for (DetectionPoint point : DetectionPoint.values()) {
            if (!point.matches(event)) {
                continue;
            }
            String key = point.keyOf(event);
            if (key == null) {
                continue;
            }
            Deque<Instant> times = counters.computeIfAbsent(point.name() + "|" + key, k -> new ArrayDeque<>());
            times.addLast(now);
            Instant oldest = now.minus(point.window);
            while (!times.isEmpty() && times.peekFirst().isBefore(oldest)) {
                times.pollFirst();
            }
            if (times.size() >= point.threshold) {
                times.clear();
                alerts.add(new Alert(point, key));
            }
        }
        return alerts;
    }

    /** Blocks a client or an account until now + duration. */
    synchronized void block(String key, Instant now, Duration duration) {
        blockedUntil.put(key, now.plus(duration));
    }

    /** True if this client or this account is currently blocked. */
    synchronized boolean isBlocked(String clientRef, String actor, Instant now) {
        return blocked(clientRef == null ? null : "c:" + clientRef, now)
                || blocked(actor == null ? null : "a:" + actor, now);
    }

    private boolean blocked(String key, Instant now) {
        if (key == null) {
            return false;
        }
        Instant until = blockedUntil.get(key);
        if (until == null) {
            return false;
        }
        if (!now.isBefore(until)) {
            blockedUntil.remove(key);                    // expired
            return false;
        }
        return true;
    }

    /** Forgets every counter and block (used when the mode changes). */
    synchronized void reset() {
        counters.clear();
        blockedUntil.clear();
    }
}
