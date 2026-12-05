package tn.supcom.eburseal.moteur;

import org.junit.jupiter.api.Test;
import tn.supcom.eburseal.commun.keys.PlatformKeys;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SealCipherTest {

    /** Test keys only: each purpose gets a different fixed byte. */
    static PlatformKeys keys(int seed) {
        return (purpose, length) -> {
            byte[] key = new byte[length];
            Arrays.fill(key, (byte) (seed + purpose.ordinal()));
            return key;
        };
    }

    static final byte[] SEAL = "a seal of about two hundred bytes".getBytes(StandardCharsets.UTF_8);

    @Test
    void roundTrip() throws Exception {
        SealCipher cipher = new SealCipher(keys(1), new SecureRandom());
        byte[] sealed = cipher.encrypt(SEAL);
        assertEquals(SEAL.length + SealCipher.OVERHEAD, sealed.length);
        assertArrayEquals(SEAL, cipher.decrypt(sealed).orElseThrow());
    }

    /** The content is not readable in the page: no clear-text bytes in the output. */
    @Test
    void theOutputHidesTheContent() throws Exception {
        byte[] sealed = new SealCipher(keys(1), new SecureRandom()).encrypt(SEAL);
        String asText = new String(sealed, StandardCharsets.ISO_8859_1);
        assertFalse(asText.contains("seal"));
    }

    /** Two copies of the same diploma never look alike (fresh nonce each time). */
    @Test
    void twoEncryptionsDiffer() throws Exception {
        SealCipher cipher = new SealCipher(keys(1), new SecureRandom());
        assertFalse(Arrays.equals(cipher.encrypt(SEAL), cipher.encrypt(SEAL)));
    }

    /** One flipped bit anywhere (nonce, content or tag) and the seal is refused. */
    @Test
    void anyChangeIsRefused() throws Exception {
        SealCipher cipher = new SealCipher(keys(1), new SecureRandom());
        byte[] sealed = cipher.encrypt(SEAL);
        for (int i = 0; i < sealed.length; i++) {
            byte[] damaged = sealed.clone();
            damaged[i] ^= 1;
            assertEquals(Optional.empty(), cipher.decrypt(damaged), "byte " + i);
        }
    }

    /** A seal made with another platform key does not open: no forging without the key. */
    @Test
    void anotherKeyCannotOpenIt() throws Exception {
        byte[] sealed = new SealCipher(keys(1), new SecureRandom()).encrypt(SEAL);
        assertTrue(new SealCipher(keys(50), new SecureRandom()).decrypt(sealed).isEmpty());
    }

    @Test
    void tooShortOrMissingIsRefused() throws Exception {
        SealCipher cipher = new SealCipher(keys(1), new SecureRandom());
        assertEquals(Optional.empty(), cipher.decrypt(new byte[SealCipher.OVERHEAD - 1]));
        assertEquals(Optional.empty(), cipher.decrypt(null));
    }

    /** The derived key is wiped after use, as PlatformKeys asks of its callers. */
    @Test
    void theDerivedKeyIsWiped() {
        byte[][] given = new byte[1][];
        PlatformKeys spy = (purpose, length) -> {
            given[0] = new byte[length];
            Arrays.fill(given[0], (byte) 7);
            return given[0];
        };
        new SealCipher(spy, new SecureRandom());
        assertArrayEquals(new byte[32], given[0]);
    }
}