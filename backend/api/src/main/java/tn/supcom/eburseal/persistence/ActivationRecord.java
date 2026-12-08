package tn.supcom.eburseal.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/** A pending account activation (task 15, deploy/db/onboarding.sql). Never updated. */
@Entity
@Table(name = "account_activation")
public class ActivationRecord {

    @Id
    @Column(name = "login", nullable = false, updatable = false, length = 64)
    private String login;

    @Column(name = "role", nullable = false, updatable = false, length = 20)
    private String role;

    @Column(name = "institution_id", nullable = false, updatable = false, length = 40)
    private String institutionId;

    /** SHA-256 of the activation token: the token itself is never stored. */
    @Column(name = "token_hash", nullable = false, updatable = false)
    private byte[] tokenHash;

    @Column(name = "created_by", nullable = false, updatable = false, length = 64)
    private String createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;

    protected ActivationRecord() {
    }

    public ActivationRecord(String login, String role, String institutionId, byte[] tokenHash,
                            String createdBy, Instant createdAt, Instant expiresAt) {
        this.login = login;
        this.role = role;
        this.institutionId = institutionId;
        this.tokenHash = tokenHash.clone();
        this.createdBy = createdBy;
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
    }

    public String login() {
        return login;
    }

    public String role() {
        return role;
    }

    public String institutionId() {
        return institutionId;
    }

    public Instant expiresAt() {
        return expiresAt;
    }
}
