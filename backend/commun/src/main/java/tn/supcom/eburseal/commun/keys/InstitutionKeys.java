package tn.supcom.eburseal.commun.keys;

import java.security.GeneralSecurityException;

/**
 * Keys of ONE institution, used to issue and seal a diploma. Obtained only for the
 * institution of the authenticated issuer (taken from the verified token, never from
 * the request), and only while its key is {@link KeyStatus#ACTIVE}.
 */
public interface InstitutionKeys {

    /** Institution identifier, e.g. "supcom". */
    String institution();

    /** Identifier of the signing key in use, e.g. "supcom-20261128". */
    String kid();

    /**
     * Ed25519 signature of {@code message} with the institution's private key.
     * The private key never leaves the key store.
     */
    byte[] sign(byte[] message) throws GeneralSecurityException;

    /**
     * Secret key of {@code length} bytes (16 to 64), derived for this institution, this kid
     * and this purpose only. Deterministic: the same arguments always give the same bytes.
     * The caller wipes the result after use.
     */
    byte[] derive(InstitutionPurpose purpose, int length);
}
