package tn.supcom.eburseal.security;

import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import tn.supcom.eburseal.iam.PasswordHasher;
import tn.supcom.eburseal.iam.TokenService;

import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Clock;
import java.time.Duration;
import java.util.Map;

/**
 * Token signing key and password hasher shared by the login endpoint and the
 * authentication mechanism.
 *
 * <p>TEMPORARY (until task A3): the token signing key is generated in memory at startup.
 * It is never written to disk, never logged, never committed. Consequence: every
 * restart invalidates all tokens (users simply log in again).
 */
@ApplicationScoped
public class AuthKeys {

    static final String KID = "auth-dev-01";
    public static final Duration TOKEN_TTL = Duration.ofMinutes(15);

    private TokenService tokens;
    private PasswordHasher hasher;

    @PostConstruct
    void init() {
        try {
            KeyPair pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
            tokens = new TokenService(pair.getPrivate(), KID, Map.of(KID, pair.getPublic()),
                    TOKEN_TTL, Clock.systemUTC());
            hasher = new PasswordHasher();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Cannot create the token signing key", e);
        }
    }

    public TokenService tokens() {
        return tokens;
    }

    public PasswordHasher hasher() {
        return hasher;
    }
}
