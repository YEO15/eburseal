package tn.supcom.eburseal.audit;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * C1: one audit log entry, independent of the storage (pure value, unit-testable).
 *
 * @param seq           position in the chain: 1, 2, 3... without gap (a deleted entry shows)
 * @param occurredAt    UTC time, microsecond precision (what PostgreSQL stores)
 * @param type          what happened
 * @param outcome       SUCCESS / FAILURE / DENIED
 * @param actor         who: account login, "anonymous", or "~" + pseudonym of an unknown login
 * @param clientRef     pseudonymised client address (HMAC), never the IP itself; may be null
 * @param correlationId id of the HTTP request, also in the response header and the server log
 * @param target        what: diploma id, endpoint... (whitelisted); may be null
 * @param prevHmac      HMAC of the previous entry (64 zeros for the first one)
 * @param hmac          HMAC over all the fields above (AuditChain)
 */
public record AuditRecord(long seq, Instant occurredAt, AuditEventType type, AuditOutcome outcome,
                          String actor, String clientRef, UUID correlationId, String target,
                          String prevHmac, String hmac) {

    public static final String GENESIS = "0".repeat(64);
    private static final Pattern HEX64 = Pattern.compile("[0-9a-f]{64}");
    private static final byte[] DOMAIN = "eburseal-audit-v1".getBytes(StandardCharsets.US_ASCII);

    public AuditRecord {
        if (seq < 1) {
            throw new IllegalArgumentException("seq starts at 1");
        }
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(outcome, "outcome");
        Objects.requireNonNull(correlationId, "correlationId");
        occurredAt = occurredAt.truncatedTo(ChronoUnit.MICROS);
        actor = Objects.requireNonNull(LogHygiene.field(actor), "actor");
        target = LogHygiene.field(target);
        if (clientRef != null && !HEX64.matcher(clientRef).matches()) {
            throw new IllegalArgumentException("clientRef must be 64 hex characters");
        }
        if (!HEX64.matcher(Objects.requireNonNull(prevHmac, "prevHmac")).matches()) {
            throw new IllegalArgumentException("prevHmac must be 64 hex characters");
        }
        if (hmac != null && !HEX64.matcher(hmac).matches()) {
            throw new IllegalArgumentException("hmac must be 64 hex characters");
        }
    }

    /** Same entry with its HMAC. */
    AuditRecord withHmac(String value) {
        return new AuditRecord(seq, occurredAt, type, outcome, actor, clientRef, correlationId, target,
                prevHmac, value);
    }

    /**
     * Unambiguous bytes covered by the HMAC: a domain tag, then every field length-prefixed
     * (like PASETO's PAE), so "ab"+"c" and "a"+"bc" can never give the same input.
     */
    byte[] macInput() {
        ByteArrayOutputStream out = new ByteArrayOutputStream(256);
        put(out, DOMAIN);
        put(out, ByteBuffer.allocate(16).putLong(seq)
                .putLong(ChronoUnit.MICROS.between(Instant.EPOCH, occurredAt)).array());
        put(out, type.name());
        put(out, outcome.name());
        put(out, actor);
        put(out, clientRef);
        put(out, correlationId.toString());
        put(out, target);
        put(out, prevHmac);
        return out.toByteArray();
    }

    private static void put(ByteArrayOutputStream out, String value) {
        if (value == null) {
            out.writeBytes(new byte[] {0});              // absent, distinct from ""
            return;
        }
        out.write(1);
        put(out, value.getBytes(StandardCharsets.UTF_8));
    }

    private static void put(ByteArrayOutputStream out, byte[] value) {
        out.writeBytes(ByteBuffer.allocate(4).putInt(value.length).array());
        out.writeBytes(value);
    }
}
