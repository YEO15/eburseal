package tn.supcom.eburseal.security;

import tn.supcom.eburseal.iam.Ed25519Keys;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/**
 * A3: Ed25519 signing keys read from the server configuration instead of being generated
 * at every start (a restart used to make every issued diploma unverifiable).
 *
 * <p>For a key named {@code <prefix>} (e.g. {@code eburseal.diploma}), WildFly provides:
 * <ul>
 *   <li>{@code <prefix>.kid}    key identifier (public);</li>
 *   <li>{@code <prefix>.public} public key, 32 bytes, base64url (public);</li>
 *   <li>{@code <prefix>.seed}   private key seed, 32 bytes, base64url — stored in
 *       standalone.xml only as an Elytron encrypted expression {@code ${ENC::...}}, whose
 *       AES key lives in a secret-key credential store (deploy/wildfly/secrets.sh);</li>
 *   <li>{@code <prefix>.previous} optional, {@code kid:public,kid:public}: older public keys
 *       still trusted for verification after a key rotation.</li>
 * </ul>
 *
 * <p>Fail-closed: missing, malformed or inconsistent keys (public key not matching the seed)
 * stop the application at startup. The only exception is an explicit development switch
 * {@value #MODE_PROPERTY}={@value #EPHEMERAL}: random keys, loudly logged, never for production.
 */
public final class SigningKeys {

    public static final String MODE_PROPERTY = "eburseal.keys.mode";
    public static final String EPHEMERAL = "ephemeral";

    private static final Logger LOG = Logger.getLogger(SigningKeys.class.getName());
    private static final Pattern KID = Pattern.compile("[A-Za-z0-9._-]{1,64}");
    private static final Base64.Decoder B64URL = Base64.getUrlDecoder();
    private static final Base64.Encoder B64URL_ENC = Base64.getUrlEncoder().withoutPadding();
    private static final int KEY_BYTES = 32;

    /** Current signing key and every public key trusted for verification (current included). */
    public record Loaded(String kid, PrivateKey privateKey, PublicKey publicKey,
                         Map<String, PublicKey> trusted) {
    }

    private SigningKeys() {
    }

    /** Reads the key from the JVM system properties set by WildFly. */
    public static Loaded load(String prefix) {
        return load(prefix, System::getProperty);
    }

    static Loaded load(String prefix, Function<String, String> properties) {
        if (EPHEMERAL.equals(properties.apply(MODE_PROPERTY))) {
            LOG.warning("EPHEMERAL keys for " + prefix + ": development only, lost at restart");
            return ephemeral(prefix);
        }
        String kid = required(properties, prefix + ".kid");
        if (!KID.matcher(kid).matches()) {
            throw new IllegalStateException(prefix + ".kid has an invalid format");
        }
        byte[] seed = decode(required(properties, prefix + ".seed"), prefix + ".seed");
        byte[] publicRaw = decode(required(properties, prefix + ".public"), prefix + ".public");
        try {
            PrivateKey privateKey = Ed25519Keys.privateFromSeed(seed);
            PublicKey publicKey = Ed25519Keys.publicFromRaw(publicRaw);
            checkPair(privateKey, publicKey, prefix);
            Map<String, PublicKey> trusted = new LinkedHashMap<>();
            trusted.put(kid, publicKey);
            trusted.putAll(previous(properties.apply(prefix + ".previous"), prefix, kid));
            LOG.info("Signing key " + prefix + " loaded (kid " + kid + ", " + trusted.size() + " trusted)");
            return new Loaded(kid, privateKey, publicKey, Map.copyOf(trusted));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(prefix + " is not a valid Ed25519 key", e);
        } finally {
            Arrays.fill(seed, (byte) 0);
        }
    }

    private static String required(Function<String, String> properties, String name) {
        String value = properties.apply(name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("Missing " + name
                    + " (run deploy/wildfly/secrets.sh, or set " + MODE_PROPERTY + "=" + EPHEMERAL + " in dev)");
        }
        if (value.startsWith("${")) {   // an expression WildFly could not resolve
            throw new IllegalStateException(name + " was not resolved by the server");
        }
        return value.strip();
    }

    private static byte[] decode(String value, String name) {
        byte[] bytes;
        try {
            bytes = B64URL.decode(value);
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException(name + " is not base64url");
        }
        if (bytes.length != KEY_BYTES) {
            throw new IllegalStateException(name + " must decode to 32 bytes");
        }
        return bytes;
    }

    /** The public key must belong to the seed: a mix-up would issue unverifiable diplomas. */
    private static void checkPair(PrivateKey privateKey, PublicKey publicKey, String prefix)
            throws GeneralSecurityException {
        byte[] probe = ("eburseal-key-check:" + prefix).getBytes(StandardCharsets.UTF_8);
        Signature signer = Signature.getInstance("Ed25519");
        signer.initSign(privateKey);
        signer.update(probe);
        byte[] signature = signer.sign();
        Signature verifier = Signature.getInstance("Ed25519");
        verifier.initVerify(publicKey);
        verifier.update(probe);
        if (!verifier.verify(signature)) {
            throw new IllegalStateException(prefix + ".public does not match " + prefix + ".seed");
        }
    }

    private static Map<String, PublicKey> previous(String value, String prefix, String currentKid)
            throws GeneralSecurityException {
        Map<String, PublicKey> out = new LinkedHashMap<>();
        if (value == null || value.isBlank()) {
            return out;
        }
        for (String entry : value.split(",")) {
            String[] parts = entry.strip().split(":", 2);
            if (parts.length != 2 || !KID.matcher(parts[0]).matches() || parts[0].equals(currentKid)
                    || out.containsKey(parts[0])) {
                throw new IllegalStateException(prefix + ".previous has an invalid entry");
            }
            out.put(parts[0], Ed25519Keys.publicFromRaw(decode(parts[1], prefix + ".previous")));
        }
        return out;
    }

    private static Loaded ephemeral(String prefix) {
        try {
            KeyPair pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
            String kid = prefix.substring(prefix.lastIndexOf('.') + 1) + "-ephemeral";
            return new Loaded(kid, pair.getPrivate(), pair.getPublic(), Map.of(kid, pair.getPublic()));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Cannot create ephemeral keys", e);
        }
    }

    /** base64url of a raw 32-byte public key (for messages and tests). */
    static String encodePublic(PublicKey key) throws GeneralSecurityException {
        return B64URL_ENC.encodeToString(Ed25519Keys.rawPublic(key));
    }

    /** Constant-time comparison helper kept here so tests can check encodings. */
    static boolean sameKey(PublicKey a, PublicKey b) throws GeneralSecurityException {
        return MessageDigest.isEqual(Ed25519Keys.rawPublic(a), Ed25519Keys.rawPublic(b));
    }
}
