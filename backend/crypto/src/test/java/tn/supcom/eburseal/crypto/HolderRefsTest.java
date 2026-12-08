package tn.supcom.eburseal.crypto;

import org.junit.jupiter.api.Test;
import tn.supcom.eburseal.commun.keys.PlatformKeys;
import tn.supcom.eburseal.commun.keys.PlatformPurpose;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HolderRefsTest {

    /** Test keys only: each purpose gets a different fixed byte. */
    static PlatformKeys keys(int seed) {
        return (purpose, length) -> {
            byte[] key = new byte[length];
            Arrays.fill(key, (byte) (seed + purpose.ordinal()));
            return key;
        };
    }

    @Test
    void sameInputsSameReference() throws Exception {
        String ref = HolderRefs.of(keys(1), "supcom", "ETU-2026-0001");
        assertTrue(ref.matches("[0-9a-f]{64}"), ref);
        assertEquals(ref, HolderRefs.of(keys(1), "supcom", "ETU-2026-0001"));
    }

    /** Known answer: HMAC-SHA256 with the key bytes 0x04 (seed 1 + HOLDER_REF), "supcom" 0x00 "ETU-1". */
    @Test
    void knownAnswer() throws Exception {
        javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
        byte[] key = new byte[32];
        Arrays.fill(key, (byte) (1 + PlatformPurpose.HOLDER_REF.ordinal()));
        mac.init(new javax.crypto.spec.SecretKeySpec(key, "HmacSHA256"));
        byte[] expected = mac.doFinal("supcom\0ETU-1".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        assertEquals(java.util.HexFormat.of().formatHex(expected), HolderRefs.of(keys(1), "supcom", "ETU-1"));
    }

    /** The same number in two institutions: two unrelated references (no linking). */
    @Test
    void institutionsAreSeparated() throws Exception {
        assertNotEquals(HolderRefs.of(keys(1), "supcom", "ETU-1"), HolderRefs.of(keys(1), "esatic", "ETU-1"));
        assertNotEquals(HolderRefs.of(keys(1), "abc", "1D"), HolderRefs.of(keys(1), "abc1", "D"));
    }

    /** Without the platform key, a reference cannot be recomputed from a guessed number. */
    @Test
    void anotherPlatformKeyGivesAnotherReference() throws Exception {
        assertNotEquals(HolderRefs.of(keys(1), "supcom", "ETU-1"), HolderRefs.of(keys(9), "supcom", "ETU-1"));
    }

    /** Hyphens are kept by the normalization, so AB-12 and A-B12 stay two students. */
    @Test
    void hyphenatedNumbersStayDistinct() throws Exception {
        assertNotEquals(HolderRefs.of(keys(1), "supcom", "AB-12"), HolderRefs.of(keys(1), "supcom", "A-B12"));
    }

    @Test
    void refusesUnnormalizedInput() {
        for (String bad : new String[] {null, "", "etu-1", "ETU 1", "-ETU", "É1", "A".repeat(65)}) {
            assertThrows(IllegalArgumentException.class, () -> HolderRefs.of(keys(1), "supcom", bad), String.valueOf(bad));
        }
        assertThrows(IllegalArgumentException.class, () -> HolderRefs.of(keys(1), "SUPCOM", "ETU-1"));
        assertThrows(IllegalArgumentException.class, () -> HolderRefs.of(keys(1), "a\0b", "ETU-1"));
    }

    /** The derived key is wiped after use. */
    @Test
    void theDerivedKeyIsWiped() throws Exception {
        byte[][] given = new byte[1][];
        PlatformKeys spy = (purpose, length) -> {
            given[0] = new byte[length];
            Arrays.fill(given[0], (byte) 7);
            return given[0];
        };
        HolderRefs.of(spy, "supcom", "ETU-1");
        assertArrayEquals(new byte[32], given[0]);
    }
}