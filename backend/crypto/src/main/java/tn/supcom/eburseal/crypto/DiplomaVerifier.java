package tn.supcom.eburseal.crypto;

import tn.supcom.eburseal.commun.IssuedDiploma;
import tn.supcom.eburseal.commun.Verdict;

import java.security.GeneralSecurityException;
import java.security.PublicKey;
import java.util.Base64;
import java.util.Map;
import java.util.Objects;
import java.util.logging.Logger;

/**
 * Verifies a presented diploma against the trusted public keys. Fail-closed: never AUTHENTIC
 * on doubt or error. Only the expected failures are caught, each at the exact call that can
 * raise it:
 * <ul>
 *   <li>signature not decodable: UNDETERMINED;</li>
 *   <li>server unable to verify (algorithm, key): UNDETERMINED, logged, never FORGED;</li>
 *   <li>anything else is a bug: it propagates (no verdict at all), and the API turns it into
 *       a generic 500 with a correlation id (GlobalExceptionMapper) instead of hiding it.</li>
 * </ul>
 */
public final class DiplomaVerifier {

    private static final Logger LOG = Logger.getLogger(DiplomaVerifier.class.getName());

    /** A trusted public key and the ONLY institution it is allowed to sign for. */
    public record TrustedKey(String institution, PublicKey publicKey) {
        public TrustedKey {
            Objects.requireNonNull(institution, "institution");
            Objects.requireNonNull(publicKey, "publicKey");
        }
    }

    private final Map<String, TrustedKey> trustedKeys;   // kid -> trusted key

    public DiplomaVerifier(Map<String, TrustedKey> trustedKeys) {
        this.trustedKeys = Map.copyOf(trustedKeys);
    }

    public Verdict verify(IssuedDiploma diploma) {
        if (diploma == null) {
            return Verdict.UNDETERMINED;
        }
        TrustedKey trusted = trustedKeys.get(diploma.kid());   // kid never null (IssuedDiploma)
        if (trusted == null) {
            return Verdict.UNDETERMINED;                     // unknown key
        }
        if (!trusted.institution().equals(diploma.institution())) {
            return Verdict.FORGED;                           // key used for another institution
        }
        byte[] signature;
        try {
            signature = Base64.getUrlDecoder().decode(diploma.signature());
        } catch (IllegalArgumentException e) {
            return Verdict.UNDETERMINED;                     // not base64url: cannot conclude
        }
        boolean valid;
        try {
            valid = SignatureEd25519.verifier(diploma.kid(), trusted.publicKey(),
                    diploma.signedPayload(), new SignatureEd25519.Sceau(diploma.kid(), signature));
        } catch (GeneralSecurityException e) {
            // Our fault, not the diploma's: a genuine diploma must not be called forged.
            // Type only in the log: never the diploma's content.
            LOG.severe("Diploma verification unavailable (server configuration): "
                    + e.getClass().getName());
            return Verdict.UNDETERMINED;
        }
        return valid ? Verdict.AUTHENTIC : Verdict.FORGED;
    }
}