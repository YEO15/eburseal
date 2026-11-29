package tn.supcom.eburseal.audit;

/** C1: result of an audited action. */
public enum AuditOutcome {
    SUCCESS,
    /** The action was attempted and failed (wrong password, forged diploma...). */
    FAILURE,
    /** The action was refused by an access rule (401, 403, IDOR, throttle). */
    DENIED
}
