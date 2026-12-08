package tn.supcom.eburseal.security;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.junit.jupiter.api.Assertions.*;

class LoginThrottleTest {

    private static final Instant T0 = Instant.parse("2026-11-28T12:00:00Z");

    @Test
    void blocksAfterFiveFailuresOnTheSameLogin() {
        LoginThrottle throttle = new LoginThrottle(Clock.fixed(T0, ZoneOffset.UTC));
        for (int i = 0; i < LoginThrottle.MAX_FAILURES_PER_LOGIN; i++) {
            assertFalse(throttle.isBlocked("alice", "10.0.0." + i));
            throttle.recordFailure("alice", "10.0.0." + i);   // different clients: still counted per login
        }
        assertTrue(throttle.isBlocked("alice", "10.0.0.99"));
        assertFalse(throttle.isBlocked("bob", "10.0.0.99"));
    }

    @Test
    void blocksAClientTryingManyLogins() {
        LoginThrottle throttle = new LoginThrottle(Clock.fixed(T0, ZoneOffset.UTC));
        for (int i = 0; i < LoginThrottle.MAX_FAILURES_PER_CLIENT; i++) {
            throttle.recordFailure("user" + i, "203.0.113.7");
        }
        assertTrue(throttle.isBlocked("someone-new", "203.0.113.7"));
    }

    @Test
    void windowExpires() {
        Instant[] now = {T0};
        Clock moving = new Clock() {
            public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
            public Clock withZone(java.time.ZoneId zone) { return this; }
            public Instant instant() { return now[0]; }
        };
        LoginThrottle throttle = new LoginThrottle(moving);
        for (int i = 0; i < LoginThrottle.MAX_FAILURES_PER_LOGIN; i++) {
            throttle.recordFailure("alice", "c");
        }
        assertTrue(throttle.isBlocked("alice", "c"));
        now[0] = T0.plus(LoginThrottle.WINDOW).plusSeconds(1);
        assertFalse(throttle.isBlocked("alice", "c"));
    }

    @Test
    void successResetsTheAccountCounter() {
        LoginThrottle throttle = new LoginThrottle(Clock.fixed(T0, ZoneOffset.UTC));
        for (int i = 0; i < LoginThrottle.MAX_FAILURES_PER_LOGIN - 1; i++) {
            throttle.recordFailure("alice", "c");
        }
        throttle.recordSuccess("alice");
        throttle.recordFailure("alice", "c");
        assertFalse(throttle.isBlocked("alice", "c"));
    }

    @Test
    void floodingTheTableDoesNotUnblockAnAccount() {
        LoginThrottle throttle = new LoginThrottle(Clock.fixed(T0, ZoneOffset.UTC));
        for (int i = 0; i < LoginThrottle.MAX_FAILURES_PER_LOGIN; i++) {
            throttle.recordFailure("alice", "198.51.100." + i);
        }
        // An attacker fills the table with random names from many addresses (before: all was cleared).
        for (int i = 0; i < 3 * LoginThrottle.MAX_ENTRIES; i++) {
            throttle.recordFailure("random-" + i, "10." + (i >> 16 & 255) + "." + (i >> 8 & 255) + "." + (i & 255));
        }
        assertTrue(throttle.isBlocked("alice", "192.0.2.1"), "alice stays blocked");
        assertTrue(throttle.tracked() <= LoginThrottle.MAX_ENTRIES, "memory stays bounded");
    }

    @Test
    void aBlockedClientSurvivesAFullTable() {
        LoginThrottle throttle = new LoginThrottle(Clock.fixed(T0, ZoneOffset.UTC));
        for (int i = 0; i < LoginThrottle.MAX_FAILURES_PER_CLIENT; i++) {
            throttle.recordFailure("user" + i, "203.0.113.7");
        }
        for (int i = 0; i < 2 * LoginThrottle.MAX_ENTRIES; i++) {
            throttle.recordFailure("x" + i, "10.1." + (i >> 8 & 255) + "." + (i & 255));
        }
        assertTrue(throttle.isBlocked("someone-new", "203.0.113.7"));
    }

    @Test
    void sameAccountWhateverTheCase() {
        LoginThrottle throttle = new LoginThrottle(Clock.fixed(T0, ZoneOffset.UTC));
        String[] variants = {"alice", "Alice", "ALICE", "aLice", "alicE"};
        for (String login : variants) {
            throttle.recordFailure(login, "c" + login);
        }
        assertTrue(throttle.isBlocked("ALiCe", "fresh"));
    }

    @Test
    void anIpv6ClientIsCountedByItsSlash64() {
        LoginThrottle throttle = new LoginThrottle(Clock.fixed(T0, ZoneOffset.UTC));
        for (int i = 0; i < LoginThrottle.MAX_FAILURES_PER_CLIENT; i++) {
            throttle.recordFailure("user" + i, "2001:db8:1:2::" + Integer.toHexString(i + 1));
        }
        assertTrue(throttle.isBlocked("other", "2001:db8:1:2:ffff:ffff:ffff:ffff"));
        assertFalse(throttle.isBlocked("other", "2001:db8:1:3::1"));
    }
}
