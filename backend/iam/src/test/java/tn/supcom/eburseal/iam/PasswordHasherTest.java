package tn.supcom.eburseal.iam;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.*;

class PasswordHasherTest {

    private final PasswordHasher hasher = new PasswordHasher();

    private static byte[] utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    /** RFC 9106, section 5.3: official Argon2id test vector. */
    @Test
    void matchesRfc9106TestVector() {
        byte[] password = filled(32, 0x01);
        byte[] salt = filled(16, 0x02);
        byte[] secret = filled(8, 0x03);
        byte[] ad = filled(12, 0x04);
        byte[] tag = PasswordHasher.argon2id(password, salt, 32, 3, 4, 32, secret, ad);
        assertEquals("0d640df58d78766c08c037a34a8b53c9d01ef0452d75b65eb52520e96b01e659",
                HexFormat.of().formatHex(tag));
    }

    @Test
    void correctPasswordIsAccepted() {
        String stored = hasher.hash(utf8("correct horse battery staple"));
        assertTrue(stored.startsWith("$argon2id$v=19$m=19456,t=2,p=1$"));
        assertTrue(hasher.verify(utf8("correct horse battery staple"), stored));
    }

    @Test
    void wrongPasswordIsRejected() {
        String stored = hasher.hash(utf8("correct horse battery staple"));
        assertFalse(hasher.verify(utf8("correct horse battery stapl"), stored));
        assertFalse(hasher.verify(new byte[0], stored));
    }

    @Test
    void sameInputGivesDifferentHashes() {
        // Random salt: two users with the same password do not share a hash (no rainbow tables).
        assertNotEquals(hasher.hash(utf8("same")), hasher.hash(utf8("same")));
    }

    @Test
    void tamperedHashIsRejected() {
        String stored = hasher.hash(utf8("secret"));
        int middle = stored.length() - 10;                  // inside the hash part
        char c = stored.charAt(middle);
        String tampered = stored.substring(0, middle) + (c == 'A' ? 'B' : 'A') + stored.substring(middle + 1);
        assertFalse(hasher.verify(utf8("secret"), tampered));

        // Non-canonical base64 (same bytes, different text) is refused too.
        char last = stored.charAt(stored.length() - 1);
        String nonCanonical = stored.substring(0, stored.length() - 1) + (char) (last + 1);
        assertFalse(hasher.verify(utf8("secret"), nonCanonical));
    }

    @Test
    void malformedStoredValuesNeverThrow() {
        for (String bad : new String[] {null, "", "plaintext", "$argon2i$v=19$m=19456,t=2,p=1$AAAA$AAAA",
                "$argon2id$v=16$m=19456,t=2,p=1$c2FsdHNhbHRzYWx0c2FsdA$aGFzaGhhc2hoYXNoaGFzaGhhc2hoYXNoaGFzaA",
                "$argon2id$v=19$m=19456,t=2,p=1$!!!!!!!!!!!!!!!!$aGFzaGhhc2hoYXNoaGFzaA"}) {
            assertFalse(hasher.verify(utf8("x"), bad));
        }
    }

    @Test
    void absurdCostParametersAreRefused() {
        // A tampered row must not make the server allocate gigabytes (denial of service).
        String salt = "c2FsdHNhbHRzYWx0c2FsdA";
        String hash = "aGFzaGhhc2hoYXNoaGFzaGhhc2hoYXNoaGFzaGhhc2g";
        assertFalse(hasher.verify(utf8("x"), "$argon2id$v=19$m=4194304,t=2,p=1$" + salt + "$" + hash));
        assertFalse(hasher.verify(utf8("x"), "$argon2id$v=19$m=19456,t=99,p=1$" + salt + "$" + hash));
        assertFalse(hasher.verify(utf8("x"), "$argon2id$v=19$m=19456,t=2,p=64$" + salt + "$" + hash));
    }

    @Test
    void oversizedPasswordIsRefused() {
        byte[] huge = new byte[PasswordHasher.MAX_PASSWORD_BYTES + 1];
        assertThrows(IllegalArgumentException.class, () -> hasher.hash(huge));
        assertFalse(hasher.verify(huge, hasher.hash(utf8("x"))));
    }

    @Test
    void dummyVerificationDoesNotThrow() {
        assertDoesNotThrow(() -> hasher.verifyDummy(utf8("whatever")));
        assertDoesNotThrow(() -> hasher.verifyDummy(null));
    }

    @Test
    void weakerParametersNeedRehash() {
        assertFalse(hasher.needsRehash(hasher.hash(utf8("x"))));
        assertTrue(hasher.needsRehash("$argon2id$v=19$m=4096,t=1,p=1$c2FsdHNhbHRzYWx0c2FsdA$aGFzaGhhc2hoYXNoaGFzaA"));
        assertTrue(hasher.needsRehash("garbage"));
    }

    private static byte[] filled(int length, int value) {
        byte[] b = new byte[length];
        Arrays.fill(b, (byte) value);
        return b;
    }
}
