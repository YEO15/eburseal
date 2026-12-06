package tn.supcom.eburseal.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * One copy of a diploma handed out (task 9, contract: Copy-Id). Append-only in the database
 * (deploy/db/issuance.sql): no setters, every column is updatable = false, and a trigger refuses
 * UPDATE, DELETE and TRUNCATE whatever the account. No personal data.
 */
@Entity
@Table(name = "diploma_copy")
public class CopyRecord {

    /** 64 random bits, 16 lowercase hex characters (contract v5, SR-DIM-06). */
    public static final Pattern COPY_ID = Pattern.compile("[0-9a-f]{16}");

    @Id
    @Column(name = "copy_id", nullable = false, updatable = false, length = 16)
    private String copyId;

    @Column(name = "diploma_id", nullable = false, updatable = false)
    private UUID diplomaId;

    @Column(name = "issued_at", nullable = false, updatable = false)
    private Instant issuedAt;

    /** Required by JPA; not for application code. */
    protected CopyRecord() {
    }

    public static CopyRecord of(String copyId, UUID diplomaId, Instant issuedAt) {
        if (copyId == null || !COPY_ID.matcher(copyId).matches()) {
            throw new IllegalArgumentException("copyId must be 16 lowercase hex characters");
        }
        CopyRecord record = new CopyRecord();
        record.copyId = copyId;
        record.diplomaId = Objects.requireNonNull(diplomaId, "diplomaId");
        record.issuedAt = Objects.requireNonNull(issuedAt, "issuedAt");
        return record;
    }

    public String copyId() {
        return copyId;
    }

    public UUID diplomaId() {
        return diplomaId;
    }

    public Instant issuedAt() {
        return issuedAt;
    }
}