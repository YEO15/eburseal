package tn.supcom.eburseal.audit;

import tn.supcom.eburseal.security.SigningKeys;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.function.Function;
import java.util.logging.Logger;

/**
 * C1: secret of the audit log, read from {@value #PROPERTY} (32 random bytes, base64url),
 * which deploy/wildfly/secrets.sh stores as an Elytron encrypted expression ${ENC::...}:
 * the key is never in the database, the repository or a clear configuration file.
 *
 * <p>Two independent keys are derived from it (HMAC(master, label)), one per use:
 * <ul>
 *   <li>chain key: seals the entries (AuditChain);</li>
 *   <li>pseudonym key: turns an IP address or an unknown login into a stable pseudonym
 *       (same input, same value: events can still be correlated), not reversible without
 *       the key (GDPR pseudonymisation; a plain SHA-256 of an IPv4 is reversed in seconds).</li>
 * </ul>
 * Fail-closed like the signing keys; random key only in the explicit development mode.
 */
public final class AuditKeys {

    public static final String PROPERTY = "eburseal.audit.key";
    private static final Logger LOG = Logger.getLogger(AuditKeys.class.getName());
    private static final HexFormat HEX = HexFormat.of();

    private final byte[] chainKey;
    private final byte[] pseudonymKey;

    private AuditKeys(byte[] master) {
        chainKey = derive(master, "eburseal-audit-chain-v1");
        pseudonymKey = derive(master, "eburseal-audit-pseudonym-v1");
    }

    public static AuditKeys load() {
        return load(System::getProperty);
    }

    static AuditKeys load(Function<String, String> properties) {
        String value = properties.apply(PROPERTY);
        if (value == null && SigningKeys.EPHEMERAL.equals(properties.apply(SigningKeys.MODE_PROPERTY))) {
            LOG.warning("EPHEMERAL audit key: development only, the chain cannot be checked after a restart");
            byte[] random = new byte[32];
            new SecureRandom().nextBytes(random);
            return new AuditKeys(random);
        }
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("Missing " + PROPERTY + " (run deploy/wildfly/secrets.sh)");
        }
        if (value.startsWith("${")) {
            throw new IllegalStateException(PROPERTY + " was not resolved by the server");
        }
        byte[] master;
        try {
            master = Base64.getUrlDecoder().decode(value.strip());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException(PROPERTY + " is not base64url");
        }
        if (master.length != 32) {
            throw new IllegalStateException(PROPERTY + " must decode to 32 bytes");
        }
        try {
            return new AuditKeys(master);
        } finally {
            Arrays.fill(master, (byte) 0);
        }
    }

    public AuditChain chain() {
        return new AuditChain(chainKey);
    }

    /** Stable, non-reversible pseudonym (64 hex) of a personal value; null stays null. */
    public String pseudonym(String value) {
        return value == null ? null : HEX.formatHex(hmac(pseudonymKey, value));
    }

    private static byte[] derive(byte[] master, String label) {
        return hmac(master, label);
    }

    private static byte[] hmac(byte[] key, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA256 unavailable", e);
        }
    }
}
