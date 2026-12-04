package tn.supcom.eburseal.commun.keys;

/** What a key derived for ONE institution may be used for. Never reuse a key across purposes. */
public enum InstitutionPurpose {

    /** Watermark of the institution (SR-DIM-02): proves WHO issued the diploma. */
    WATERMARK,

    /** Fingerprint of a copy (SR-DIM-01): proves to WHOM a copy was given. */
    FINGERPRINT
}
