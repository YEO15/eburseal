package tn.supcom.eburseal.commun;

/** Registry status of a diploma, used by the verdict (SR-DIM-05). */
public enum DiplomaStatus {
    ACTIVE,
    REVOKED,
    /** Not found in the registry: the verdict cannot be AUTHENTIC. */
    UNKNOWN
}
