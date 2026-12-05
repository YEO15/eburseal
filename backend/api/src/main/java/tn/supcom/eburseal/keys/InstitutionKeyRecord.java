package tn.supcom.eburseal.keys;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/** A row of institution_key (deploy/db/institution-keys.sql). Package-private on purpose. */
@Entity
@Table(name = "institution_key")
public class InstitutionKeyRecord {

    static final String ACTIVE = "ACTIVE";
    static final String RETIRED = "RETIRED";

    @Id
    @Column(name = "kid", nullable = false, updatable = false, length = 64)
    private String kid;

    @Column(name = "institution_id", nullable = false, updatable = false, length = 40)
    private String institutionId;

    @Column(name = "status", nullable = false, length = 10)
    private String status;

    @Column(name = "public_key", nullable = false, updatable = false)
    private byte[] publicKey;

    @Column(name = "sealed_seed", nullable = false, updatable = false)
    private byte[] sealedSeed;

    @Column(name = "sealed_mark_key", nullable = false, updatable = false)
    private byte[] sealedMarkKey;

    @Column(name = "created_at", nullable = false, updatable = false, insertable = false)
    private Instant createdAt;

    @Column(name = "retired_at")
    private Instant retiredAt;

    /** Required by JPA. */
    protected InstitutionKeyRecord() {
    }

    InstitutionKeyRecord(String kid, String institutionId, byte[] publicKey, byte[] sealedSeed, byte[] sealedMarkKey) {
        this.kid = kid;
        this.institutionId = institutionId;
        this.status = ACTIVE;
        this.publicKey = publicKey.clone();
        this.sealedSeed = sealedSeed.clone();
        this.sealedMarkKey = sealedMarkKey.clone();
    }

    String kid() {
        return kid;
    }

    String institutionId() {
        return institutionId;
    }

    String status() {
        return status;
    }

    byte[] publicKey() {
        return publicKey.clone();
    }

    byte[] sealedSeed() {
        return sealedSeed.clone();
    }

    byte[] sealedMarkKey() {
        return sealedMarkKey.clone();
    }

    void retire(Instant when) {
        this.status = RETIRED;
        this.retiredAt = when;
    }
}
