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
    /** An auditor checked the integrity of this log. */
    AUDIT_CHECKED,
    /**
     * Privilege elevation (role change of an account). Reserved: roles are changed offline
     * today (AccountTool + users file); the future admin endpoint must write this event.
     */
    PRIVILEGE_CHANGE
}
