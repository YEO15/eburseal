package tn.supcom.eburseal.api;

import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.Initialized;
import jakarta.enterprise.event.Observes;
import tn.supcom.eburseal.crypto.DiplomaIssuer;
import tn.supcom.eburseal.crypto.DiplomaVerifier;
import tn.supcom.eburseal.security.SigningKeys;

import java.util.HashMap;
import java.util.Map;

/**
 * Provides the issuer and the verifier to the REST resources.
 *
 * <p>A3: the signing key comes from the server (SigningKeys, prefix {@value #PREFIX}): it
 * survives restarts, so a diploma stays verifiable. Older keys listed in
 * {@code eburseal.diploma.previous} remain trusted for verification after a rotation.
 * Loaded at application start: a missing or invalid key stops the deployment (fail-closed).
 */
@ApplicationScoped
public class DiplomaKeys {

    static final String INSTITUTION = "supcom";
    static final String PREFIX = "eburseal.diploma";

    private DiplomaIssuer issuer;
    private DiplomaVerifier verifier;

    @PostConstruct
    void init() {
        SigningKeys.Loaded keys = SigningKeys.load(PREFIX);
        issuer = new DiplomaIssuer(INSTITUTION, keys.kid(), keys.privateKey());
        Map<String, DiplomaVerifier.TrustedKey> trusted = new HashMap<>();
        keys.trusted().forEach((kid, key) -> trusted.put(kid, new DiplomaVerifier.TrustedKey(INSTITUTION, key)));
        verifier = new DiplomaVerifier(trusted);
    }

    /** Forces the loading at startup instead of at the first request. */
    void onStart(@Observes @Initialized(ApplicationScoped.class) Object event) {
        issuer();
    }

    public DiplomaIssuer issuer() {
        return issuer;
    }

    public DiplomaVerifier verifier() {
        return verifier;
    }
}
