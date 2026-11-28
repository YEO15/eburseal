package tn.supcom.eburseal.security;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tn.supcom.eburseal.iam.Ed25519Keys;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SigningKeysTest {

    private static final String P = "eburseal.diploma";
    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();

    private final Map<String, String> props = new HashMap<>();
    private String seed;
    private String pub;

    @BeforeEach
    void setUp() throws Exception {
        byte[] raw = new byte[32];
        new SecureRandom().nextBytes(raw);
        seed = B64.encodeToString(raw);
        // Public key derived from the seed by the JDK (sign with seed, check with derived key).
        KeyPair derived = derive(raw);
        pub = B64.encodeToString(Ed25519Keys.rawPublic(derived.getPublic()));
        props.put(P + ".kid", "supcom-2026-11");
        props.put(P + ".seed", seed);
        props.put(P + ".public", pub);
    }

    /** Public key of a seed: OpenSSL gives it in production; here we rebuild it from a fresh pair. */
    private static KeyPair derive(byte[] seed) throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("Ed25519");
        generator.initialize(255, new SecureRandom() {
            @Override
            public void nextBytes(byte[] bytes) {
                System.arraycopy(seed, 0, bytes, 0, Math.min(seed.length, bytes.length));
            }
        });
        return generator.generateKeyPair();
    }

    private SigningKeys.Loaded load() {
        return SigningKeys.load(P, props::get);
    }

    @Test
    void validKeysAreLoaded() throws Exception {
        SigningKeys.Loaded keys = load();
        assertEquals("supcom-2026-11", keys.kid());
        assertEquals(1, keys.trusted().size());
        assertEquals(pub, SigningKeys.encodePublic(keys.publicKey()));
    }

    @Test
    void sameSeedGivesSameKeyAcrossRestarts() throws Exception {
        // The whole point of A3: two loads (= two starts) give the same key.
        assertTrue(SigningKeys.sameKey(load().publicKey(), load().publicKey()));
    }

    @Test
    void missingValuesStopTheStart() {
        for (String name : new String[] {".kid", ".seed", ".public"}) {
            String saved = props.remove(P + name);
            assertThrows(IllegalStateException.class, this::load, name);
            props.put(P + name, saved);
        }
    }

    @Test
    void unresolvedExpressionIsRefused() {
        props.put(P + ".seed", "${ENC::eburseal:RUxZAUMQ}");
        IllegalStateException e = assertThrows(IllegalStateException.class, this::load);
        assertTrue(e.getMessage().contains("not resolved"));
    }

    @Test
    void publicKeyOfAnotherSeedIsRefused() throws Exception {
        KeyPair other = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        props.put(P + ".public", B64.encodeToString(Ed25519Keys.rawPublic(other.getPublic())));
        IllegalStateException e = assertThrows(IllegalStateException.class, this::load);
        assertTrue(e.getMessage().contains("does not match"));
    }

    @Test
    void malformedValuesAreRefused() {
        props.put(P + ".kid", "bad kid!");
        assertThrows(IllegalStateException.class, this::load);
        props.put(P + ".kid", "ok");
        props.put(P + ".seed", "AAAA");                  // too short
        assertThrows(IllegalStateException.class, this::load);
        props.put(P + ".seed", "not base64 !!!");
        assertThrows(IllegalStateException.class, this::load);
    }

    @Test
    void previousKeysStayTrustedAfterRotation() throws Exception {
        KeyPair old = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        props.put(P + ".previous", "supcom-2026-01:" + B64.encodeToString(Ed25519Keys.rawPublic(old.getPublic())));
        SigningKeys.Loaded keys = load();
        assertEquals(2, keys.trusted().size());
        assertTrue(SigningKeys.sameKey(old.getPublic(), keys.trusted().get("supcom-2026-01")));
    }

    @Test
    void invalidPreviousEntriesAreRefused() {
        for (String bad : new String[] {"nocolon", "supcom-2026-11:" + pub, "x:AAAA", "a b:" + pub}) {
            props.put(P + ".previous", bad);
            assertThrows(IllegalStateException.class, this::load, bad);
        }
    }

    @Test
    void ephemeralModeIsExplicitOnly() {
        props.clear();
        assertThrows(IllegalStateException.class, this::load);       // default: required
        props.put(SigningKeys.MODE_PROPERTY, SigningKeys.EPHEMERAL);
        assertEquals("diploma-ephemeral", load().kid());
    }
}
