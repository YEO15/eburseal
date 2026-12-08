package tn.supcom.eburseal.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.envers.Audited;
import tn.supcom.eburseal.commun.IssuedDiploma;

import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * One issued diploma as stored in PostgreSQL (B2).
 * Pseudonymous data only (no name). The signed fields can never change after insertion:
 * no setters, every column except "revoked" and "revoked_at" is updatable = false, and the
 * database account itself may only update those two (deploy/db/schema.sql, revocation.sql).
 * History (Envers): every insert or update also writes a full copy of the row in
 * diploma_aud, linked to a Revision (who, when, which request), in the same transaction.
 */
@Entity
@Table(name = "diploma")
@Audited
public class DiplomaRecord {

    @Id
    @Column(name = "diploma_id", nullable = false, updatable = false)
    private UUID diplomaId;

    @Column(name = "institution", nullable = false, updatable = false, length = 40)
    private String institution;

    @Column(name = "holder_ref", nullable = false, updatable = false, length = 64)
    private String holderRef;

    @Column(name = "title", nullable = false, updatable = false, length = 120)
    private String title;

    @Column(name = "issue_year", nullable = false, updatable = false)
    private int issueYear;

    @Column(name = "kid", nullable = false, updatable = false, length = 64)
    private String kid;

    @Column(name = "signature", nullable = false, updatable = false, length = 86)
    private String signature;

    @Column(name = "issued_at", nullable = false, updatable = false)
    private Instant issuedAt;

    @Column(name = "revoked", nullable = false)
    private boolean revoked;

    /** Task 11: when the diploma was revoked; null while it is valid. */
    @Column(name = "revoked_at")
    private Instant revokedAt;

    /** Required by JPA; not for application code. */
    protected DiplomaRecord() {
    }

    /** Record of a diploma that has just been issued (and therefore already validated and signed). */
    public static DiplomaRecord of(IssuedDiploma diploma, Instant issuedAt) {
        Objects.requireNonNull(diploma, "diploma");
        DiplomaRecord record = new DiplomaRecord();
        record.diplomaId = UUID.fromString(diploma.diplomaId());
        record.institution = diploma.institution();
        record.holderRef = diploma.holderRef();
        record.title = diploma.title();
        record.issueYear = diploma.year();
        record.kid = diploma.kid();
        record.signature = diploma.signature();
        record.issuedAt = Objects.requireNonNull(issuedAt, "issuedAt");
        record.revoked = false;
        return record;
    }

    /** Back to the signed form; the IssuedDiploma constructor validates every field again. */
    public IssuedDiploma toDiploma() {
        return new IssuedDiploma(diplomaId.toString(), institution, holderRef, title, issueYear, kid, signature);
    }

    public UUID id() {
        return diplomaId;
    }

    public String institution() {
        return institution;
    }

    public Instant issuedAt() {
        return issuedAt;
    }

    public boolean revoked() {
        return revoked;
    }

    public Optional<Instant> revokedAt() {
        return Optional.ofNullable(revokedAt);
    }

    /**
     * Task 11: revokes the diploma at {@code when}. Final: a second call changes nothing and
     * returns false (the first date stays). The database enforces the same rule (trigger).
     */
    public boolean revoke(Instant when) {
        Objects.requireNonNull(when, "when");
        if (revoked) {
            return false;
        }
        revoked = true;
        revokedAt = when;
        return true;
    }
}