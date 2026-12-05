package tn.supcom.eburseal.commun.keys;

/** Life cycle of an institution's key pair. */
public enum KeyStatus {

    /** Current key: may issue and verify. */
    ACTIVE,

    /** Replaced by a newer key (rotation): verifies diplomas issued before, issues nothing. */
    RETIRED,

    /** Institution suspended: issues nothing; its past diplomas stay verifiable. */
    SUSPENDED
}
