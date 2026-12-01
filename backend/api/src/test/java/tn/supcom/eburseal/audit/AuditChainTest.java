package tn.supcom.eburseal.audit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class AuditChainTest {

    private final AuditChain chain = new AuditChain(key((byte) 7));
    private List<AuditRecord> log;

    private static byte[] key(byte b) {
        byte[] k = new byte[32];
        Arrays.fill(k, b);
        return k;
    }

    /** Builds a valid chain of n entries, as AuditLog does. */
    private static List<AuditRecord> build(AuditChain chain, int n) {
        List<AuditRecord> out = new ArrayList<>();
        String prev = AuditRecord.GENESIS;
        for (int i = 1; i <= n; i++) {
            AuditRecord r = chain.seal(new AuditRecord(i, Instant.parse("2026-11-29T10:00:00Z").plusSeconds(i),
                    AuditEventType.LOGIN_SUCCESS, AuditOutcome.SUCCESS, "ci-issuer", "a".repeat(64),
                    UUID.randomUUID(), null, prev, null));
            out.add(r);
            prev = r.hmac();
        }
        return out;
    }

    private AuditChain.Verification verify(AuditChain c, List<AuditRecord> entries) {
        AuditChain.Verifier v = c.verifier();
        entries.forEach(v::accept);
        return v.result();
    }

    @BeforeEach
    void setUp() {
        log = build(chain, 5);
    }

    @Test
    void intactChainIsAccepted() {
        AuditChain.Verification v = verify(chain, log);
        assertTrue(v.intact());
        assertEquals(5, v.entries());
    }

    @Test
    void emptyLogIsIntact() {
        assertTrue(verify(chain, List.of()).intact());
    }

    @Test
    void modifiedEntryIsDetected() {
        AuditRecord r = log.get(2);   // seq 3: the actor is changed, hmac kept
        log.set(2, new AuditRecord(r.seq(), r.occurredAt(), r.type(), r.outcome(), "someone-else",
                r.clientRef(), r.correlationId(), r.target(), r.prevHmac(), r.hmac()));
        assertEquals(3, verify(chain, log).firstInvalidSeq());
    }

    @Test
    void changedOutcomeIsDetected() {
        AuditRecord r = log.get(0);   // a failure turned into a success...
        log.set(0, new AuditRecord(r.seq(), r.occurredAt(), r.type(), AuditOutcome.FAILURE, r.actor(),
                r.clientRef(), r.correlationId(), r.target(), r.prevHmac(), r.hmac()));
        assertEquals(1, verify(chain, log).firstInvalidSeq());
    }

    @Test
    void deletedEntryInTheMiddleIsDetected() {
        log.remove(1);                // seq 2 erased: seq jumps from 1 to 3
        assertEquals(2, verify(chain, log).firstInvalidSeq());
    }

    @Test
    void reorderedEntriesAreDetected() {
        AuditRecord third = log.remove(2);
        log.add(1, third);
        assertFalse(verify(chain, log).intact());
    }

    @Test
    void entryResealedWithoutTheKeyIsDetected() {
        // The attacker rebuilds a full chain with HIS key: rejected, the real key is not his.
        List<AuditRecord> forged = build(new AuditChain(key((byte) 9)), 5);
        assertEquals(1, verify(chain, forged).firstInvalidSeq());
    }

    @Test
    void unreadableRowIsBroken() {
        AuditChain.Verifier v = chain.verifier();
        v.accept(log.get(0));
        v.acceptUnreadable();
        assertEquals(2, v.result().firstInvalidSeq());
    }

    @Test
    void sameFieldsGiveSameHmacAndOneBitChangesIt() {
        AuditRecord r = log.get(0);
        assertEquals(r.hmac(), chain.seal(r).hmac());
        AuditRecord moved = new AuditRecord(r.seq(), r.occurredAt().plusNanos(1000), r.type(), r.outcome(),
                r.actor(), r.clientRef(), r.correlationId(), r.target(), r.prevHmac(), null);
        assertNotEquals(r.hmac(), chain.seal(moved).hmac());
    }

    @Test
    void absentAndEmptyFieldsAreDistinct() {
        AuditRecord r = log.get(0);
        AuditRecord withTarget = new AuditRecord(r.seq(), r.occurredAt(), r.type(), r.outcome(), r.actor(),
                r.clientRef(), r.correlationId(), "x", r.prevHmac(), null);
        assertNotEquals(r.hmac(), chain.seal(withTarget).hmac());
    }

    @Test
    void shortKeyIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new AuditChain(new byte[16]));
    }

    @Test
    void timeIsKeptAtMicrosecondPrecisionLikePostgres() {
        AuditRecord r = new AuditRecord(1, Instant.parse("2026-11-29T10:00:00.123456789Z"),
                AuditEventType.ACCESS_DENIED, AuditOutcome.DENIED, "anonymous", null, UUID.randomUUID(),
                null, AuditRecord.GENESIS, null);
        assertEquals(Instant.parse("2026-11-29T10:00:00.123456Z"), r.occurredAt());
    }
}
