package tn.supcom.eburseal.onboarding;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.transaction.Transactional;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import tn.supcom.eburseal.audit.AuditEventType;
import tn.supcom.eburseal.audit.AuditLog;
import tn.supcom.eburseal.audit.AuditOutcome;
import tn.supcom.eburseal.keys.KeyVault;
import tn.supcom.eburseal.persistence.AccountRecord;
import tn.supcom.eburseal.persistence.ActivationRecord;
import tn.supcom.eburseal.persistence.InstitutionRecord;
import tn.supcom.eburseal.security.AuthKeys;
import tn.supcom.eburseal.security.Roles;

/**
 * Task 15: a new institution joins EburSeal.
 *
 * <ol>
 *   <li>The platform administrator creates it: the institution, its first key (task 13) and a
 *       single-use activation link for its administrator, in ONE transaction.</li>
 *   <li>The administrator hands the link over (no e-mail server: out of band, on purpose).</li>
 *   <li>The institution's administrator opens it and chooses a password: the account is
 *       created, the link deleted. Only the SHA-256 of the token is ever stored.</li>
 * </ol>
 * Inputs are already validated (OnboardingRules); every method re-checks the state it relies on.
 */
@ApplicationScoped
public class Onboarding {

    /** Why a request could not be served; the resource turns it into an HTTP status. */
    public enum Refusal { NOT_FOUND, CONFLICT, NOT_ACTIVE }

    public static final class RefusedException extends Exception {
        private final Refusal reason;

        RefusedException(Refusal reason) {
            super(reason.name(), null, false, false);
            this.reason = reason;
        }

        public Refusal reason() {
            return reason;
        }
    }

    /** What the administrator hands over. The token exists only in this answer. */
    public record Activation(String login, String token, Instant expiresAt) {
    }

    public record Created(String institutionId, String kid, Activation activation) {
    }

    /** pendingAdmins: administrator links handed out and not used yet (they can be withdrawn). */
    public record Listed(String institutionId, String name, String status, String kid,
                         List<PendingInvitation> pendingAdmins) {
    }

    /** The account created by an activation (for the audit log). */
    public record Activated(String login, String institutionId) {
    }

    @PersistenceContext(unitName = "eburseal")
    EntityManager em;

    @Inject
    KeyVault keys;

    @Inject
    AuthKeys auth;

    @Inject
    AuditLog audit;

    @Transactional
    public List<Listed> list() {
        Instant now = Instant.now();
        purgeExpired(now);
        java.util.Map<String, List<PendingInvitation>> pending = em.createQuery(
                        "SELECT a FROM ActivationRecord a WHERE a.role = :r ORDER BY a.login", ActivationRecord.class)
                .setParameter("r", Roles.INSTITUTION_ADMIN)
                .setMaxResults(1000)
                .getResultList().stream()
                .collect(java.util.stream.Collectors.groupingBy(ActivationRecord::institutionId,
                        java.util.stream.Collectors.mapping(a -> PendingInvitation.of(a, now),
                                java.util.stream.Collectors.toList())));
        return em.createQuery("SELECT i FROM InstitutionRecord i ORDER BY i.institutionId", InstitutionRecord.class)
                .setMaxResults(500)
                .getResultList().stream()
                .map(i -> new Listed(i.institutionId(), i.name(), i.status(),
                        keys.activeKid(i.institutionId()).orElse(null),
                        pending.getOrDefault(i.institutionId(), List.of())))
                .toList();
    }

    /**
     * The institution, its first signing key and its administrator's activation link. The audit
     * entries (PRIVILEGE_CHANGE, KEY_ROTATION) are written before the commit: if they cannot be
     * written, nothing is created (C1: a signing key never exists without its trace).
     */
    @Transactional(rollbackOn = RefusedException.class)
    public Created createInstitution(String institutionId, String name, String adminLogin, String createdBy,
                                     HttpServletRequest http) throws RefusedException {
        if (em.find(InstitutionRecord.class, institutionId) != null) {
            throw new RefusedException(Refusal.CONFLICT);
        }
        em.persist(new InstitutionRecord(institutionId, name, InstitutionRecord.ACTIVE));
        em.flush();                                      // the key references the institution
        String kid = keys.rotate(institutionId);
        Activation activation = newActivation(adminLogin, Roles.INSTITUTION_ADMIN, institutionId, createdBy);
        em.flush();                                      // a refused row fails here, before anything is audited
        audit.record(AuditEventType.PRIVILEGE_CHANGE, AuditOutcome.SUCCESS, createdBy, "inst:" + institutionId, http);
        audit.record(AuditEventType.KEY_ROTATION, AuditOutcome.SUCCESS, createdBy, kid, http);
        return new Created(institutionId, kid, activation);
    }

    /** The new ACTIVE key of an institution and the key it replaces, if any. */
    public record Rotated(String kid, Optional<String> retired) {
    }

    /**
     * Creates the signing key of an ACTIVE institution, or renews it (the previous key is RETIRED:
     * diplomas already issued stay verifiable). For an institution created outside onboarding
     * (accounts imported by import-accounts.sh) and for a yearly or emergency rotation.
     * The KEY_ROTATION entry is written before the commit: the new key and its audit entry are
     * committed together or not at all (C1).
     */
    @Transactional(rollbackOn = RefusedException.class)
    public Rotated rotateKey(String institutionId, String actor, HttpServletRequest http) throws RefusedException {
        requireActive(institutionId);
        Optional<String> previous = keys.activeKid(institutionId);
        String kid = keys.rotate(institutionId);
        em.flush();                                      // the key rows are written before the audit entry
        audit.record(AuditEventType.KEY_ROTATION, AuditOutcome.SUCCESS, actor, kid, http);
        return new Rotated(kid, previous);
    }

    /** A new administrator for an existing, ACTIVE institution (the first one lost, or a second one). */
    @Transactional(rollbackOn = RefusedException.class)
    public Activation inviteAdmin(String institutionId, String login, String createdBy) throws RefusedException {
        requireActive(institutionId);
        return newActivation(login, Roles.INSTITUTION_ADMIN, institutionId, createdBy);
    }

    /**
     * ACTIVE or SUSPENDED. A suspended institution's staff can no longer log in (UserDirectory)
     * nor activate a link; its diplomas stay verifiable, marked as such (KeyVault.lookup).
     * Returns false if the status was already the requested one.
     */
    @Transactional(rollbackOn = RefusedException.class)
    public boolean changeStatus(String institutionId, String status) throws RefusedException {
        InstitutionRecord institution = em.find(InstitutionRecord.class, institutionId);
        if (institution == null) {
            throw new RefusedException(Refusal.NOT_FOUND);
        }
        if (status.equals(institution.status())) {
            return false;
        }
        institution.changeStatus(status);
        return true;
    }

    /**
     * Uses a link: empty if the token is unknown or expired, or the institution not ACTIVE.
     * Single use even under concurrent requests: the row is deleted first, and only the
     * request that actually deleted it goes on.
     */
    @Transactional(rollbackOn = RefusedException.class)
    public Optional<Activated> activate(String token, byte[] clientHash) throws RefusedException {
        List<ActivationRecord> found = em.createQuery(
                        "SELECT a FROM ActivationRecord a WHERE a.tokenHash = :h", ActivationRecord.class)
                .setParameter("h", OnboardingRules.tokenHash(token))
                .getResultList();
        if (found.isEmpty() || !found.getFirst().expiresAt().isAfter(Instant.now())) {
            return Optional.empty();
        }
        ActivationRecord activation = found.getFirst();
        InstitutionRecord institution = em.find(InstitutionRecord.class, activation.institutionId());
        if (institution == null || !InstitutionRecord.ACTIVE.equals(institution.status())) {
            return Optional.empty();
        }
        int deleted = em.createQuery("DELETE FROM ActivationRecord a WHERE a.login = :l AND a.tokenHash = :h")
                .setParameter("l", activation.login())
                .setParameter("h", OnboardingRules.tokenHash(token))
                .executeUpdate();
        if (deleted != 1) {
            return Optional.empty();                     // used by a concurrent request
        }
        if (loginTaken(activation.login())) {
            throw new RefusedException(Refusal.CONFLICT);
        }
        em.persist(new AccountRecord(activation.login(), activation.role(), activation.institutionId(),
                auth.hasher().hash(clientHash), AccountRecord.ACTIVE));
        return Optional.of(new Activated(activation.login(), activation.institutionId()));
    }

    /** Task 16: a member of an institution's staff, as its administrator sees it (no hash). */
    public record StaffMember(String login, String role, String status) {
    }

    /**
     * A link handed out and not used yet, expired or not. secondsLeft is computed by the server
     * (0 once expired): the page does not depend on the clock of the user's computer.
     */
    public record PendingInvitation(String login, String role, Instant expiresAt, boolean expired, long secondsLeft) {
        static PendingInvitation of(ActivationRecord a, Instant now) {
            long left = Math.max(0, java.time.Duration.between(now, a.expiresAt()).toSeconds());
            return new PendingInvitation(a.login(), a.role(), a.expiresAt(), !a.expiresAt().isAfter(now), left);
        }
    }

    public record Staff(List<StaffMember> accounts, List<PendingInvitation> invitations) {
    }

    /**
     * Expired links are kept EXPIRED_KEPT (30 days), so that an administrator sees who never activated
     * his account, then deleted here (no scheduled job to run on the server).
     */
    private void purgeExpired(Instant now) {
        em.createQuery("DELETE FROM ActivationRecord a WHERE a.expiresAt < :limit")
                .setParameter("limit", now.minus(OnboardingRules.EXPIRED_KEPT))
                .executeUpdate();
    }

    /** Task 16: the accounts and links (pending or expired) of ONE institution, the caller's own. */
    @Transactional
    public Staff staff(String institutionId) {
        List<StaffMember> accounts = em.createQuery(
                        "SELECT a FROM AccountRecord a WHERE a.institutionId = :i ORDER BY a.login", AccountRecord.class)
                .setParameter("i", institutionId)
                .setMaxResults(1000)
                .getResultList().stream()
                .map(a -> new StaffMember(a.login(), a.role(), a.status()))
                .toList();
        Instant now = Instant.now();
        purgeExpired(now);
        List<PendingInvitation> invitations = em.createQuery(
                        "SELECT a FROM ActivationRecord a WHERE a.institutionId = :i ORDER BY a.login", ActivationRecord.class)
                .setParameter("i", institutionId)
                .setMaxResults(1000)
                .getResultList().stream()
                .map(a -> PendingInvitation.of(a, now))
                .toList();
        return new Staff(accounts, invitations);
    }

    /** Task 16: an institution's administrator invites an issuer of HIS institution. */
    @Transactional(rollbackOn = RefusedException.class)
    public Activation inviteIssuer(String institutionId, String login, String createdBy) throws RefusedException {
        requireActive(institutionId);
        return newActivation(login, Roles.ISSUER, institutionId, createdBy);
    }

    /**
     * Task 16: disables or re-enables an ISSUER of the given institution. Unknown login, an
     * account of another institution or an administrator: the same NOT_FOUND (no oracle, and an
     * administrator cannot lock himself or a colleague out). Returns false if already so.
     */
    @Transactional(rollbackOn = RefusedException.class)
    public boolean changeIssuerStatus(String institutionId, String login, String status) throws RefusedException {
        requireActive(institutionId);
        AccountRecord account = em.find(AccountRecord.class, login);
        if (account == null || !institutionId.equals(account.institutionId()) || !Roles.ISSUER.equals(account.role())) {
            throw new RefusedException(Refusal.NOT_FOUND);
        }
        if (status.equals(account.status())) {
            return false;
        }
        account.changeStatus(status);
        return true;
    }

    /** Task 16: withdraws an issuer's link not used yet (sent to the wrong person, for instance). */
    @Transactional(rollbackOn = RefusedException.class)
    public void cancelIssuerInvitation(String institutionId, String login) throws RefusedException {
        cancelInvitation(institutionId, login, Roles.ISSUER);
    }

    /** Task 15: the platform administrator withdraws an institution administrator's link. */
    @Transactional(rollbackOn = RefusedException.class)
    public void cancelAdminInvitation(String institutionId, String login) throws RefusedException {
        cancelInvitation(institutionId, login, Roles.INSTITUTION_ADMIN);
    }

    /**
     * A new link for an invitation of this institution, pending or expired, in ONE transaction:
     * the old link is deleted, so two valid links never exist for the same person.
     */
    @Transactional(rollbackOn = RefusedException.class)
    public Activation renewIssuerInvitation(String institutionId, String login, String createdBy) throws RefusedException {
        requireActive(institutionId);
        cancelInvitation(institutionId, login, Roles.ISSUER);
        em.flush();
        return newActivation(login, Roles.ISSUER, institutionId, createdBy);
    }

    /** Same, for an institution administrator's link (platform administrator). */
    @Transactional(rollbackOn = RefusedException.class)
    public Activation renewAdminInvitation(String institutionId, String login, String createdBy) throws RefusedException {
        requireActive(institutionId);
        cancelInvitation(institutionId, login, Roles.INSTITUTION_ADMIN);
        em.flush();
        return newActivation(login, Roles.INSTITUTION_ADMIN, institutionId, createdBy);
    }

    /** Only a link of this institution AND of this role: anything else is NOT_FOUND. */
    private void cancelInvitation(String institutionId, String login, String role) throws RefusedException {
        int deleted = em.createQuery("DELETE FROM ActivationRecord a WHERE a.login = :l"
                        + " AND a.institutionId = :i AND a.role = :r")
                .setParameter("l", login)
                .setParameter("i", institutionId)
                .setParameter("r", role)
                .executeUpdate();
        if (deleted != 1) {
            throw new RefusedException(Refusal.NOT_FOUND);
        }
    }

    private void requireActive(String institutionId) throws RefusedException {
        InstitutionRecord institution = em.find(InstitutionRecord.class, institutionId);
        if (institution == null) {
            throw new RefusedException(Refusal.NOT_FOUND);
        }
        if (!InstitutionRecord.ACTIVE.equals(institution.status())) {
            throw new RefusedException(Refusal.NOT_ACTIVE);
        }
    }

    private Activation newActivation(String login, String role, String institutionId, String createdBy)
            throws RefusedException {
        if (loginTaken(login)) {
            throw new RefusedException(Refusal.CONFLICT);
        }
        // An expired link for the same name is replaced; a live one is a conflict.
        List<ActivationRecord> pending = em.createQuery(
                        "SELECT a FROM ActivationRecord a WHERE lower(a.login) = :l", ActivationRecord.class)
                .setParameter("l", login.toLowerCase(Locale.ROOT))
                .getResultList();
        Instant now = Instant.now();
        for (ActivationRecord old : pending) {
            if (old.expiresAt().isAfter(now)) {
                throw new RefusedException(Refusal.CONFLICT);
            }
            em.remove(old);
        }
        em.flush();
        String token = OnboardingRules.newToken();
        Instant expiresAt = now.plus(OnboardingRules.ACTIVATION_TTL);
        em.persist(new ActivationRecord(login, role, institutionId, OnboardingRules.tokenHash(token),
                createdBy, now, expiresAt));
        return new Activation(login, token, expiresAt);
    }

    /** "Alice" and "alice" are the same name (look-alike accounts). */
    private boolean loginTaken(String login) {
        return !em.createQuery("SELECT a.login FROM AccountRecord a WHERE lower(a.login) = :l", String.class)
                .setParameter("l", login.toLowerCase(Locale.ROOT))
                .setMaxResults(1)
                .getResultList().isEmpty();
    }
}
