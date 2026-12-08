package tn.supcom.eburseal.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/**
 * An account as stored in PostgreSQL (task 14, deploy/db/accounts.sql).
 * The login, role and institution never change (updatable = false, and the database account
 * may only update status and password_hash). The hash never leaves the security package:
 * no toString, and UserDirectory is its only reader.
 */
@Entity
@Table(name = "account")
public class AccountRecord {

    public static final String ACTIVE = "ACTIVE";
    public static final String DISABLED = "DISABLED";

    @Id
    @Column(name = "login", nullable = false, updatable = false, length = 64)
    private String login;

    @Column(name = "role", nullable = false, updatable = false, length = 20)
    private String role;

    @Column(name = "institution_id", updatable = false, length = 40)
    private String institutionId;

    @Column(name = "password_hash", nullable = false, length = 200)
    private String passwordHash;

    @Column(name = "status", nullable = false, length = 10)
    private String status;

    @Column(name = "created_at", nullable = false, updatable = false, insertable = false)
    private Instant createdAt;

    /** Required by JPA; not for application code. */
    protected AccountRecord() {
    }

    /** For tests and, from task 16, for the creation of an account. */
    public AccountRecord(String login, String role, String institutionId, String passwordHash, String status) {
        this.login = login;
        this.role = role;
        this.institutionId = institutionId;
        this.passwordHash = passwordHash;
        this.status = status;
    }

    public String login() {
        return login;
    }

    public String role() {
        return role;
    }

    /** Null for platform roles (ADMINISTRATEUR, AUDITEUR, UTILISATEUR). */
    public String institutionId() {
        return institutionId;
    }

    public String passwordHash() {
        return passwordHash;
    }

    public String status() {
        return status;
    }

    /** Task 16: ACTIVE or DISABLED (checked by the database too). */
    public void changeStatus(String newStatus) {
        this.status = newStatus;
    }
}
