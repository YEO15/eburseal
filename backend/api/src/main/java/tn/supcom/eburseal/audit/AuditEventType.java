package tn.supcom.eburseal.audit;

/** C1: security events written to the audit log (stored by name, never renamed). */
public enum AuditEventType {
    /** Login accepted, token issued. */
    LOGIN_SUCCESS,
    /** Login refused (unknown account or wrong password: same event, the log is internal). */
    LOGIN_FAILURE,
    /** Login refused by the brute-force throttle (429). */
    LOGIN_THROTTLED,
    /** Bearer token refused (forged, expired, wrong scheme...). */
    TOKEN_REJECTED,
    /** Role check failed on an endpoint (401 anonymous, 403 authenticated). */
    ACCESS_DENIED,
    /** Diploma issuance (SUCCESS) or issuance refused for another institution (DENIED). */
    DIPLOMA_ISSUED,
    /** Stored diploma downloaded by its institution (SUCCESS) or refused / IDOR attempt (DENIED). */
    DIPLOMA_READ,
    /** Public verification: SUCCESS = AUTHENTIC, FAILURE = FORGED. */
    DIPLOMA_VERIFIED,
    /**
     * Public verification that could not conclude (UNDETERMINED: unknown key, unreadable input,
     * server unable to verify). Kept apart from DIPLOMA_VERIFIED FAILURE so that a server-side
     * fault never makes honest employers look like a fraud campaign.
     */
    DIPLOMA_UNDETERMINED,
    /** An auditor checked the integrity of this log. */
    AUDIT_CHECKED,
    /** Request body refused as malformed (400): fuzzing, injection attempts. */
    INPUT_REJECTED,
    /** A decoy was touched (fake "admin" account or fake /api/admin route): no honest use. */
    DECOY_TOUCHED,
    /** The intrusion detector raised an alert (target = detection point id). */
    INTRUSION_DETECTED,
    /**
     * Privilege elevation (role change of an account). Reserved: roles are changed offline
     * today (AccountTool + users file); the future admin endpoint must write this event.
     */
    PRIVILEGE_CHANGE,
    /** Task 21: public page of a diploma (QR code). FAILURE: unknown id (possible enumeration). */
    REGISTRY_LOOKUP,
    /** Task 21: an institution's diploma template (background or layout) changed. */
    TEMPLATE_CHANGE,
    /**
     * Task 16: an institution's signing key created or renewed by the platform administrator
     * (target: the new key id). The previous key is RETIRED: still trusted for verification.
     */
    KEY_ROTATION,
    /**
     * Task 11: a diploma revoked by its institution (SUCCESS, target: the diploma id), or a
     * revocation refused for an unknown id or another institution's diploma (DENIED).
     */
    DIPLOMA_REVOKED
}
