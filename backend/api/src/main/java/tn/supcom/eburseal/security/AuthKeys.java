package tn.supcom.eburseal.security;

import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.Initialized;
import jakarta.enterprise.event.Observes;
import tn.supcom.eburseal.iam.PasswordHasher;
import tn.supcom.eburseal.iam.TokenService;

import java.time.Clock;
import java.time.Duration;

/**
 * Token signing key and password hasher shared by the login endpoint and the
 * authentication mechanism.
 *
 * <p>A3: the token signing key comes from the server (SigningKeys, prefix {@value #PREFIX}),
 * so tokens stay valid across a restart and the key is never generated nor stored by the
 * application. Loaded at application start: a missing key stops the deployment.
 */
@ApplicationScoped
public class AuthKeys {

    static final String PREFIX = "eburseal.token";
    public static final Duration TOKEN_TTL = Duration.ofMinutes(15);

    private TokenService tokens;
    private PasswordHasher hasher;

    @PostConstruct
    void init() {
        SigningKeys.Loaded keys = SigningKeys.load(PREFIX);
        tokens = new TokenService(keys.privateKey(), keys.kid(), keys.trusted(), TOKEN_TTL, Clock.systemUTC());
        hasher = new PasswordHasher();
    }

    /** Forces the loading at startup instead of at the first request. */
    void onStart(@Observes @Initialized(ApplicationScoped.class) Object event) {
        tokens();
    }

    public TokenService tokens() {
        return tokens;
    }

    public PasswordHasher hasher() {
        return hasher;
    }
}
