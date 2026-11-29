package tn.supcom.eburseal.audit;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class LogHygieneTest {

    @Test
    void ordinaryFieldsAreKept() {
        assertEquals("ci-issuer", LogHygiene.field("ci-issuer"));
        assertEquals("POST:/api/diplomas", LogHygiene.field("POST:/api/diplomas"));
        assertEquals("1f0c9f8e-3b2a-4c1d-9e8f-0a1b2c3d4e5f", LogHygiene.field("1f0c9f8e-3b2a-4c1d-9e8f-0a1b2c3d4e5f"));
        assertNull(LogHygiene.field(null));
    }

    @Test
    void crlfInjectionNeverReachesAField() {
        // Classic log forging: a fake second line "... LOGIN_SUCCESS admin".
        assertEquals(LogHygiene.INVALID, LogHygiene.field("bob\r\n2026-11-29 AUDIT LOGIN_SUCCESS admin"));
        assertEquals(LogHygiene.INVALID, LogHygiene.field("bob admin"));
        assertEquals(LogHygiene.INVALID, LogHygiene.field("x' OR '1'='1"));
        assertEquals(LogHygiene.INVALID, LogHygiene.field("<script>"));
        assertEquals(LogHygiene.INVALID, LogHygiene.field("a".repeat(65)));
        assertEquals(LogHygiene.INVALID, LogHygiene.field(""));
    }

    @Test
    void neutralizeRemovesEveryLineBreakAndBoundsTheLength() {
        String out = LogHygiene.neutralize("a\rb\nc\u0085d e f\tg\u0000h");
        assertEquals("a_b_c_d_e_f_g_h", out);
        assertEquals(LogHygiene.MAX_TEXT, LogHygiene.neutralize("x".repeat(10_000)).length());
        assertEquals("", LogHygiene.neutralize(null));
    }

    @Test
    void recordAppliesTheWhitelist() {
        AuditRecord r = new AuditRecord(1, Instant.now(), AuditEventType.DIPLOMA_READ, AuditOutcome.DENIED,
                "ci-issuer", null, UUID.randomUUID(), "../../etc/passwd\n", AuditRecord.GENESIS, null);
        assertEquals(LogHygiene.INVALID, r.target());
    }

    @Test
    void serverLogLineIsOneLineOfJsonWithoutPersonalData() {
        AuditChain chain = new AuditChain(new byte[32]);
        AuditRecord r = chain.seal(new AuditRecord(4, Instant.parse("2026-11-29T10:00:00Z"),
                AuditEventType.LOGIN_FAILURE, AuditOutcome.FAILURE, "bob\r\nadmin", "c".repeat(64),
                UUID.fromString("1f0c9f8e-3b2a-4c1d-9e8f-0a1b2c3d4e5f"), null, AuditRecord.GENESIS, null));
        String line = AuditLog.json(r);
        assertFalse(line.contains("\n") || line.contains("\r"));
        assertTrue(line.startsWith("{\"seq\":4,"));
        assertTrue(line.contains("\"actor\":\"invalid\""));
        assertTrue(line.contains("\"client\":\"cccccccccccccccc\""));   // shortened pseudonym only
        assertTrue(line.contains("\"hmac\":\"" + r.hmac() + "\""));    // anchor for tail truncation
    }
}
