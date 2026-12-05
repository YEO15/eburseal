package tn.supcom.eburseal.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class PublicRateLimitTest {

    private static final Instant T0 = Instant.parse("2026-12-05T20:00:00Z");

    /** A clock that the test moves forward. */
    private static final class Moving extends Clock {
        Instant now = T0;

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }

    @Test
    void aPersonPassesAScriptIsStopped() {
        PublicRateLimit limit = new PublicRateLimit(new Moving());
        for (int i = 0; i < PublicRateLimit.MAX_PER_CLIENT; i++) {
            assertTrue(limit.allow("1.2.3.4"));
        }
        assertFalse(limit.allow("1.2.3.4"));
        assertTrue(limit.allow("5.6.7.8"), "other clients are not affected");
    }

    @Test
    void theWindowSlides() {
        Moving clock = new Moving();
        PublicRateLimit limit = new PublicRateLimit(clock);
        for (int i = 0; i < PublicRateLimit.MAX_PER_CLIENT; i++) {
            limit.allow("1.2.3.4");
        }
        assertFalse(limit.allow("1.2.3.4"));
        clock.now = T0.plus(PublicRateLimit.WINDOW).plusSeconds(1);
        assertTrue(limit.allow("1.2.3.4"), "allowed again once the window has passed");
    }

    @Test
    void ipv6ClientsAreCountedByTheirNetwork() {
        assertEquals("2001:db8:1:2::/64", PublicRateLimit.key("2001:db8:1:2:aaaa::1"));
        assertEquals("2001:db8:1:2::/64", PublicRateLimit.key("[2001:0db8:0001:0002:ffff:eeee:dddd:cccc]"));
        assertEquals("0:0:0:0::/64", PublicRateLimit.key("::1"));
        PublicRateLimit limit = new PublicRateLimit(new Moving());
        for (int i = 0; i < PublicRateLimit.MAX_PER_CLIENT; i++) {
            assertTrue(limit.allow("2001:db8:1:2::" + Integer.toHexString(i + 1)));
        }
        assertFalse(limit.allow("2001:db8:1:2::ffff"), "a new address in the same /64 gives no new budget");
    }

    /** YEO's review of #73: flooding the table with new addresses must not reset a client near its limit. */
    @Test
    void floodingTheTableDoesNotResetAnAttacker() {
        PublicRateLimit limit = new PublicRateLimit(new Moving());
        for (int i = 0; i < PublicRateLimit.MAX_PER_CLIENT; i++) {
            limit.allow("6.6.6.6");
        }
        for (int i = 0; i < PublicRateLimit.MAX_ENTRIES + 500; i++) {
            limit.allow("10." + (i >> 16 & 255) + "." + (i >> 8 & 255) + "." + (i & 255));
        }
        assertFalse(limit.allow("6.6.6.6"), "still refused after the flood");
        assertTrue(limit.tracked() <= PublicRateLimit.MAX_ENTRIES, "memory stays bounded: " + limit.tracked());
    }
}
