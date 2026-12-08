package tn.supcom.eburseal.crypto;

import tn.supcom.eburseal.commun.IssueRequest;
import tn.supcom.eburseal.commun.IssuedDiploma;
import tn.supcom.eburseal.commun.keys.InstitutionKeys;

import java.security.GeneralSecurityException;
import java.security.PrivateKey;
import java.util.Base64;
import java.util.Objects;
import java.util.UUID;

/**
 * Issues diplomas for ONE institution, with ONE signing key.
 * The institution is fixed here (from the authenticated issuer), never taken from the request.
 */
public final class DiplomaIssuer {

    private final String institution;
    private final String kid;
    private final PrivateKey signingKey;

    public DiplomaIssuer(String institution, String kid, PrivateKey signingKey) {
        this.institution = Objects.requireNonNull(institution, "institution");
        this.kid = Objects.requireNonNull(kid, "kid");
        this.signingKey = Objects.requireNonNull(signingKey, "signingKey");
    }

    public IssuedDiploma issue(IssueRequest request) throws GeneralSecurityException {
        Objects.requireNonNull(request, "request");
        String diplomaId = UUID.randomUUID().toString();
        var payload = IssuedDiploma.payload(diplomaId, institution, kid, request);
        var seal = SignatureEd25519.signer(kid, signingKey, payload);
        String signature = Base64.getUrlEncoder().withoutPadding().encodeToString(seal.valeur());
        return new IssuedDiploma(diplomaId, institution, request.holderRef(),
                request.title(), request.year(), kid, signature);
    }

    /**
     * Task 9: issues with the keys of the vault (task 13). The institution and the kid come from
     * {@code keys} (the ACTIVE key of the caller's institution), never from the request, and the
     * private key never leaves the vault: only the canonical bytes (JCS) are handed to it, the same
     * bytes {@link DiplomaVerifier} checks.
     */
    public static IssuedDiploma issue(InstitutionKeys keys, IssueRequest request) throws GeneralSecurityException {
        Objects.requireNonNull(keys, "keys");
        Objects.requireNonNull(request, "request");
        String diplomaId = UUID.randomUUID().toString();
        byte[] signed = keys.sign(Jcs.canoniser(IssuedDiploma.payload(diplomaId, keys.institution(), keys.kid(), request)));
        String signature = Base64.getUrlEncoder().withoutPadding().encodeToString(signed);
        return new IssuedDiploma(diplomaId, keys.institution(), request.holderRef(),
                request.title(), request.year(), keys.kid(), signature);
    }
}