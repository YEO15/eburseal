package tn.supcom.eburseal.crypto;

import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.SignatureException;
import java.util.Objects;

/**
 * SR-NRP-01 — Ed25519 signature (native Java JCA) of the JCS-canonicalized bytes.
 * Verification distinguishes two failures that must never be confused:
 * <ul>
 *   <li>the signature is wrong (the diploma's fault): {@code false};</li>
 *   <li>the server cannot verify (missing algorithm, unusable key: our fault): the
 *       {@link GeneralSecurityException} propagates, so a misconfigured server never
 *       declares a genuine diploma forged.</li>
 * </ul>
 */
public final class SignatureEd25519 {

    private static final String ALGO = "Ed25519";

    /** Signature détachée : le kid de la clé qui a signé + les 64 octets Ed25519. */
    public record Sceau(String kid, byte[] valeur) {
        public Sceau {
            Objects.requireNonNull(kid, "kid");
            Objects.requireNonNull(valeur, "valeur");
        }
    }

    private SignatureEd25519() {}

    public static KeyPair genererPaire() throws GeneralSecurityException {
        return KeyPairGenerator.getInstance(ALGO).generateKeyPair();
    }

    public static Sceau signer(String kid, PrivateKey cle, Object donnees)
            throws GeneralSecurityException {
        Signature s = Signature.getInstance(ALGO);
        s.initSign(cle);
        s.update(Jcs.canoniser(donnees));
        return new Sceau(kid, s.sign());
    }

    /**
     * @return true only if the signature is valid for these data, this key and this kid
     * @throws GeneralSecurityException the server cannot verify (configuration error),
     *         which says nothing about the diploma
     */
    public static boolean verifier(String kidAttendu, PublicKey cle, Object donnees, Sceau sceau)
            throws GeneralSecurityException {
        if (!kidAttendu.equals(sceau.kid())) {
            return false;                                  // wrong key version
        }
        Signature s = Signature.getInstance(ALGO);         // NoSuchAlgorithmException: propagates
        s.initVerify(cle);                                 // InvalidKeyException: propagates
        byte[] canonical;
        try {
            canonical = Jcs.canoniser(donnees);
        } catch (IllegalArgumentException e) {
            return false;                                  // not canonicalizable: could never have been signed
        }
        s.update(canonical);
        try {
            return s.verify(sceau.valeur());
        } catch (SignatureException e) {
            return false;                                  // malformed signature bytes: the diploma's fault
        }
    }
}