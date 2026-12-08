package tn.supcom.eburseal.commun.keys;

/**
 * What a platform-wide key may be used for. These keys are the same for every institution,
 * because they are needed BEFORE the issuing institution is known (it is read from the seal).
 */
public enum PlatformPurpose {

    /** Pseudo-random choice of the disjoint 8x8 blocks of each layer (SR-DIM-01). */
    PLACEMENT,

    /** Reference pattern used to re-align a resized or shifted picture (SR-DIM-04). */
    SYNC_PATTERN,

    /** Encryption of the seal's content (SR-DIM-03). */
    SEAL_ENCRYPTION,

    /**
     * HMAC of the student number (contract v5, holderRef): the number itself is never stored.
     * Added last: the other purposes keep their derivation (the vault derives by name).
     */
    HOLDER_REF
}
