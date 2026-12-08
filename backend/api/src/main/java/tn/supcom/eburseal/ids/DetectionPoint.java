package tn.supcom.eburseal.ids;

import tn.supcom.eburseal.audit.AuditEventType;
import tn.supcom.eburseal.audit.AuditLog;
import tn.supcom.eburseal.audit.AuditOutcome;
import tn.supcom.eburseal.audit.AuditRecord;

import java.time.Duration;

/**
 * Application-level intrusion detection points, in the spirit of OWASP AppSensor: each one
 * watches a kind of audit event that honest use almost never produces in numbers, counted
 * per client (pseudonymised address) or per account, within a sliding window.
 *
 * <p>A network IDS (Snort, Suricata) sees only encrypted TLS here; the application knows that
 * a request was a forged token, an IDOR attempt or a decoy, and can react to it.
 */
public enum DetectionPoint {

    /** AE2: many failed logins from one client (brute force, password spraying). */
    AE2_BRUTE_FORCE(AuditEventType.LOGIN_FAILURE, null, Key.CLIENT, 10, Duration.ofMinutes(5)),
    /** ACE3: an authenticated account asks for diplomas it may not read (IDOR enumeration). */
    ACE3_IDOR(AuditEventType.DIPLOMA_READ, AuditOutcome.DENIED, Key.ACTOR, 3, Duration.ofMinutes(10)),
    /** ACE2: an account repeatedly calls endpoints of a role it does not have (privilege probing). */
    ACE2_PRIVILEGE_PROBING(AuditEventType.ACCESS_DENIED, AuditOutcome.DENIED, Key.ACTOR, 5, Duration.ofMinutes(10)),
    /** SE: forged, tampered or alg=none tokens from one client. */
    SE_FORGED_TOKENS(AuditEventType.TOKEN_REJECTED, null, Key.CLIENT, 3, Duration.ofMinutes(5)),
    /** IE: malformed bodies from one client (fuzzing, injection payloads). */
    IE_MALFORMED_INPUT(AuditEventType.INPUT_REJECTED, null, Key.CLIENT, 10, Duration.ofMinutes(5)),
    /** Forged diplomas submitted in bulk to the public verification (fraud campaign). */
    FRAUD_FORGED_DIPLOMAS(AuditEventType.DIPLOMA_VERIFIED, AuditOutcome.FAILURE, Key.CLIENT, 5, Duration.ofMinutes(10)),
    /**
     * Inconclusive verifications in bulk (e.g. invented key ids, to avoid FRAUD_FORGED_DIPLOMAS).
     * Higher threshold: a misconfigured server makes every verification UNDETERMINED, and must
     * not block honest employers checking a few diplomas (that fault is logged as SEVERE).
     */
    FRAUD_UNVERIFIABLE_DIPLOMAS(AuditEventType.DIPLOMA_UNDETERMINED, null, Key.CLIENT, 20, Duration.ofMinutes(10)),
    /**
     * Task 21: unknown ids asked to the public registry (QR code page) from one client. A real
     * QR code names an existing diploma: a series of misses is someone trying ids.
     */
    ENUM_REGISTRY(AuditEventType.REGISTRY_LOOKUP, AuditOutcome.FAILURE, Key.CLIENT, 10, Duration.ofMinutes(5)),
    /** HT: a decoy was touched. No honest user does that: one is enough. */
    HT_DECOY(AuditEventType.DECOY_TOUCHED, null, Key.CLIENT, 1, Duration.ofMinutes(1));

    /** What the counter is attached to. */
    enum Key { CLIENT, ACTOR }

    private final AuditEventType type;
    private final AuditOutcome outcome;
    final Key key;
    final int threshold;
    final Duration window;

    DetectionPoint(AuditEventType type, AuditOutcome outcome, Key key, int threshold, Duration window) {
        this.type = type;
        this.outcome = outcome;
        this.key = key;
        this.threshold = threshold;
        this.window = window;
    }

    /** True if this event counts for this detection point. */
    boolean matches(AuditRecord event) {
        if (event.type() != type || (outcome != null && event.outcome() != outcome)) {
            return false;
        }
        // Per-account points only make sense for an authenticated account.
        return key != Key.ACTOR || !AuditLog.ANONYMOUS.equals(event.actor());
    }

    /** Counter key of an event, or null if the event has none (no client address). */
    String keyOf(AuditRecord event) {
        return key == Key.CLIENT
                ? (event.clientRef() == null ? null : "c:" + event.clientRef())
                : "a:" + event.actor();
    }
}
