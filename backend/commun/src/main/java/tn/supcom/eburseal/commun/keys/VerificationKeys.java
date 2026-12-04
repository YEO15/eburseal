package tn.supcom.eburseal.commun.keys;

import java.security.PublicKey;

/**
 * What is needed to verify a diploma of one institution: its public key and the secret keys
 * derived to detect its marks. Available for every status, so a diploma issued before a
 * rotation or a suspension stays verifiable.
 */
public interface VerificationKeys {

    /** Institution the key belongs to: a seal naming another institution is FORGED. */
    String institution();

    String kid();

    KeyStatus status();

    /** Ed25519 public key (public by nature: may be shown, logged or published). */
    PublicKey publicKey();

    /** Same derivation as {@link InstitutionKeys#derive}: same purpose, same bytes. */
    byte[] derive(InstitutionPurpose purpose, int length);
}
