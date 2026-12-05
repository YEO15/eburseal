package tn.supcom.eburseal.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/**
 * An institution as stored in PostgreSQL (task 14, deploy/db/accounts.sql).
 * Read-only for now: approval and suspension come with task 15.
 */
@Entity
@Table(name = "institution")
public class InstitutionRecord {

    public static final String ACTIVE = "ACTIVE";

    @Id
    @Column(name = "institution_id", nullable = false, updatable = false, length = 40)
    private String institutionId;

    @Column(name = "name", nullable = false, length = 120)
    private String name;

    @Column(name = "status", nullable = false, length = 10)
    private String status;

    @Column(name = "created_at", nullable = false, updatable = false, insertable = false)
    private Instant createdAt;

    /** Required by JPA; not for application code. */
    protected InstitutionRecord() {
    }

    /** For tests and, from task 15, for the approval of a new institution. */
    public InstitutionRecord(String institutionId, String name, String status) {
        this.institutionId = institutionId;
        this.name = name;
        this.status = status;
    }

    public String institutionId() {
        return institutionId;
    }

    public String name() {
        return name;
    }

    public String status() {
        return status;
    }
}
