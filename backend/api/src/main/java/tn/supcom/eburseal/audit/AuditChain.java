package tn.supcom.eburseal.audit;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;

/**
 * C1: HMAC-SHA256 chaining of the audit log.
 *
 * <p>{@code hmac(n) = HMAC(key, fields(n) || hmac(n-1))}. Changing, inserting or removing an
 * entry in the middle breaks every following link; the sequence number shows a removed
 * entry even if the attacker recomputes nothing. Without the key (kept in the Elytron
 * credential store, not in the database) nobody can rebuild a valid chain, not even the
 * database owner.
 *
 * <p>Limit (stated, not hidden): removing the LAST entries leaves a shorter but valid chain.
 * Mitigation: each entry is also written to the server log (other storage, other account),
 * where the latest seq and hmac can be compared with the database.
 */
public final class AuditChain {

    private static final String ALGORITHM = "HmacSHA256";
    private static final HexFormat HEX = HexFormat.of();

    private final SecretKeySpec key;

    public AuditChain(byte[] key) {
        if (key == null || key.length < 32) {
            throw new IllegalArgumentException("audit chain key must be at least 32 bytes");
        }
        this.key = new SecretKeySpec(key, ALGORITHM);
    }

    /** Returns the entry with its HMAC computed. */
    public AuditRecord seal(AuditRecord entry) {
        return entry.withHmac(mac(entry));
    }

    /** Result of a full verification. firstInvalidSeq is 0 when the chain is intact. */
    public record Verification(long entries, long firstInvalidSeq) {
        public boolean intact() {
            return firstInvalidSeq == 0;
        }
    }

    /** Incremental verifier: feed entries in seq order (works on a stream of any size). */
    public final class Verifier {
        private long expectedSeq = 1;
        private String previous = AuditRecord.GENESIS;
        private long count;
        private long firstInvalid;

        public void accept(AuditRecord entry) {
            count++;
            if (firstInvalid != 0) {
                return;
            }
            boolean ok = entry.seq() == expectedSeq
                    && entry.prevHmac().equals(previous)
                    && entry.hmac() != null
                    && MessageDigest.isEqual(entry.hmac().getBytes(StandardCharsets.US_ASCII),
                                             mac(entry).getBytes(StandardCharsets.US_ASCII));
            if (!ok) {
                firstInvalid = expectedSeq;
                return;
            }
            expectedSeq++;
            previous = entry.hmac();
        }

        /** A stored row that cannot even be read back as an entry (malformed field): broken. */
        public void acceptUnreadable() {
            count++;
            if (firstInvalid == 0) {
                firstInvalid = expectedSeq;
            }
        }

        public Verification result() {
            return new Verification(count, firstInvalid);
        }
    }

    public Verifier verifier() {
        return new Verifier();
    }

    private String mac(AuditRecord entry) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(key);
            return HEX.formatHex(mac.doFinal(entry.macInput()));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA256 unavailable", e);
        }
    }
}
