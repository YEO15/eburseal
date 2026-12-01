package tn.supcom.eburseal.audit;

import org.junit.jupiter.api.Test;
import tn.supcom.eburseal.security.SigningKeys;

import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class AuditKeysTest {

    private static final String KEY = Base64.getUrlEncoder().withoutPadding().encodeToString(new byte[32]);

    private static AuditKeys load(Map<String, String> props) {
        return AuditKeys.load(props::get);
    }

    @Test
    void missingKeyStopsTheStart() {
        assertThrows(IllegalStateException.class, () -> load(Map.of()));
    }

    @Test
    void unresolvedOrMalformedKeyIsRefused() {
        assertThrows(IllegalStateException.class, () -> load(Map.of(AuditKeys.PROPERTY, "${ENC::eburseal:xyz}")));
        assertThrows(IllegalStateException.class, () -> load(Map.of(AuditKeys.PROPERTY, "not base64 !")));
        assertThrows(IllegalStateException.class, () -> load(Map.of(AuditKeys.PROPERTY, "AAAA")));
    }

    @Test
    void ephemeralKeyOnlyWhenExplicitlyRequested() {
        assertNotNull(load(Map.of(SigningKeys.MODE_PROPERTY, SigningKeys.EPHEMERAL)));
    }

    @Test
    void pseudonymIsStableKeyedAndNotTheValue() {
        AuditKeys keys = load(Map.of(AuditKeys.PROPERTY, KEY));
        String p = keys.pseudonym("196.203.10.5");
        assertEquals(p, load(Map.of(AuditKeys.PROPERTY, KEY)).pseudonym("196.203.10.5"));   // correlation
        assertTrue(p.matches("[0-9a-f]{64}"));
        assertFalse(p.contains("196"));
        String otherKey = Base64.getUrlEncoder().withoutPadding().encodeToString(new byte[] {
                1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28,
                29, 30, 31, 32});
        assertNotEquals(p, load(Map.of(AuditKeys.PROPERTY, otherKey)).pseudonym("196.203.10.5"));
        assertNull(keys.pseudonym(null));
    }

    @Test
    void chainAndPseudonymKeysAreSeparated() {
        // The chain key is derived, not the master key itself: sealing with the raw master fails.
        AuditKeys keys = load(Map.of(AuditKeys.PROPERTY, KEY));
        AuditRecord r = new AuditRecord(1, Instant.EPOCH, AuditEventType.AUDIT_CHECKED, AuditOutcome.SUCCESS,
                "auditor", null, UUID.randomUUID(), null, AuditRecord.GENESIS, null);
        assertNotEquals(keys.chain().seal(r).hmac(), new AuditChain(new byte[32]).seal(r).hmac());
    }
}
