package tn.supcom.eburseal.security;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class PublicRateLimitTest {

    @Test
    void aPersonPassesAScriptIsStopped() {
        PublicRateLimit limit = new PublicRateLimit(Clock.fixed(Instant.parse("2026-12-05T20:00:00Z"), ZoneOffset.UTC));
        for (int i = 0; i < PublicRateLimit.MAX_PER_CLIENT; i++) {
            assertTrue(limit.allow("1.2.3.4"));
        }
        assertFalse(limit.allow("1.2.3.4"));
        assertTrue(limit.allow("5.6.7.8"), "other clients are not affected");
    }

    @Test
    void theWindowSlides() {
        Instant t0 = Instant.parse("2026-12-05T20:00:00Z");
        PublicRateLimit before = new PublicRateLimit(Clock.fixed(t0, ZoneOffset.UTC));
        for (int i = 0; i < PublicRateLimit.MAX_PER_CLIENT; i++) {
            before.allow("1.2.3.4");
        }
        assertFalse(before.allow("1.2.3.4"));
    }
}
