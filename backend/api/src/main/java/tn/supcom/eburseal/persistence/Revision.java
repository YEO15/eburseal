package tn.supcom.eburseal.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.envers.RevisionEntity;
import org.hibernate.envers.RevisionNumber;
import org.hibernate.envers.RevisionTimestamp;

import java.util.UUID;

/**
 * One Envers revision (table revinfo, deploy/db/schema.sql): created automatically, in the same
 * transaction, every time an @Audited entity changes. Our own mapping instead of Envers' default,
 * so that the schema is ours (Hibernate only validates it) and each revision says WHO made the
 * change and WHICH request: the correlation id links it to the C1 audit_event entry.
 * Append-only: no setters, every column updatable = false, INSERT and SELECT only for the app.
 */
@Entity
@Table(name = "revinfo")
@RevisionEntity(RevisionAuthorListener.class)
public class Revision {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)   // numbered by PostgreSQL, never by the client
    @RevisionNumber
    @Column(name = "rev", nullable = false, updatable = false)
    private long rev;

    @RevisionTimestamp
    @Column(name = "rev_timestamp", nullable = false, updatable = false)
    private long timestamp;                               // epoch milliseconds, set by Envers

    @Column(name = "actor", nullable = false, updatable = false, length = 64)
    private String actor;

    @Column(name = "correlation_id", nullable = false, updatable = false)
    private UUID correlationId;

    /** Required by JPA and Envers; not for application code. */
    protected Revision() {
    }

    /** Filled once by RevisionAuthorListener, before the insert; no other writer. */
    void attribute(String actor, UUID correlationId) {
        this.actor = actor;
        this.correlationId = correlationId;
    }

    public long rev() {
        return rev;
    }

    public String actor() {
        return actor;
    }

    public UUID correlationId() {
        return correlationId;
    }
}