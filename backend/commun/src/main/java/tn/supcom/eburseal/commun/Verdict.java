package tn.supcom.eburseal.commun;

/**
 * Outcome of a diploma verification.
 * Fail-closed: anything that cannot be proven authentic is never reported as AUTHENTIC.
 */
public enum Verdict {

    /** The signature is valid for the presented data and a known issuer key. */
    AUTHENTIC,

    /** The data or the signature was altered: the signature does not match. */
    FORGED,

    /**
     * A real diploma, withdrawn by its institution (task 11, SR-DIM-05): the signature is valid,
     * but the registry says it no longer counts. Never AUTHENTIC, and not FORGED either: the
     * holder did not fake anything, so the employer is told the true reason.
     */
    REVOKED,

    /** The verification could not be completed (unreadable input, unknown key, ...). */
    UNDETERMINED
}