package tn.supcom.eburseal.audit;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

/**
 * C1: storage form of an AuditRecord (table audit_event, deploy/db/audit.sql).
 * Insert-only: no setters, every column updatable = false, and the database account of the
 * application has INSERT and SELECT only on this table.
 */
@Entity
@Table(name = "audit_event")
public class AuditEvent {

    @Id
    @Column(name = "seq", nullable = false, updatable = false)
    private long seq;

    @Column(name = "occurred_at", nullable = false, updatable = false)
    private Instant occurredAt;

    @Column(name = "event_type", nullable = false, updatable = false, length = 40)
    private String eventType;

    @Column(name = "outcome", nullable = false, updatable = false, length = 10)
    private String outcome;

    @Column(name = "actor", nullable = false, updatable = false, length = 64)
    private String actor;

    @Column(name = "client_ref", updatable = false, length = 64)
    private String clientRef;

    @Column(name = "correlation_id", nullable = false, updatable = false)
    private UUID correlationId;

    @Column(name = "target", updatable = false, length = 64)
    private String target;

    @Column(name = "prev_hmac", nullable = false, updatable = false, length = 64)
    private String prevHmac;

    @Column(name = "hmac", nullable = false, updatable = false, length = 64, unique = true)
    private String hmac;

    /** Required by JPA; not for application code. */
    protected AuditEvent() {
    }

    static AuditEvent of(AuditRecord r) {
        if (r.hmac() == null) {
            throw new IllegalArgumentException("only sealed entries are stored");
        }
        AuditEvent e = new AuditEvent();
        e.seq = r.seq();
        e.occurredAt = r.occurredAt();
        e.eventType = r.type().name();
        e.outcome = r.outcome().name();
        e.actor = r.actor();
        e.clientRef = r.clientRef();
        e.correlationId = r.correlationId();
        e.target = r.target();
        e.prevHmac = r.prevHmac();
        e.hmac = r.hmac();
        return e;
    }

    /** Back to the value; throws IllegalArgumentException if a stored field is malformed. */
    AuditRecord toRecord() {
        return new AuditRecord(seq, occurredAt, AuditEventType.valueOf(eventType),
                AuditOutcome.valueOf(outcome), actor, clientRef, correlationId, target, prevHmac, hmac);
    }

    long seq() {
        return seq;
    }
}
