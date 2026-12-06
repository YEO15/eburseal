package tn.supcom.eburseal.moteur;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Optional;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReedSolomonTest {

    private final Random random = new Random(42);   // fixed seed: the same run every time

    private byte[] data() {
        byte[] data = new byte[ReedSolomon.DATA];
        random.nextBytes(data);
        return data;
    }

    /** Changes {@code count} different bytes, each to another value. */
    private byte[] damage(byte[] codeword, int count) {
        byte[] damaged = codeword.clone();
        int[] positions = random.ints(0, ReedSolomon.LENGTH).distinct().limit(count).toArray();
        for (int p : positions) {
            damaged[p] ^= (byte) (1 + random.nextInt(255));
        }
        return damaged;
    }

    @Test
    void theCodewordKeepsTheDataAndAddsParity() {
        byte[] data = data();
        byte[] codeword = ReedSolomon.encode(data);
        assertEquals(ReedSolomon.LENGTH, codeword.length);
        assertArrayEquals(data, Arrays.copyOf(codeword, ReedSolomon.DATA));
        assertArrayEquals(data, ReedSolomon.decode(codeword).orElseThrow());
    }

    @Test
    void repairsUpTo32WrongBytes() {
        for (int errors = 1; errors <= ReedSolomon.MAX_ERRORS; errors++) {
            byte[] data = data();
            byte[] damaged = damage(ReedSolomon.encode(data), errors);
            assertArrayEquals(data, ReedSolomon.decode(damaged).orElseThrow(), errors + " errors");
        }
    }

    /** Errors in the parity bytes, or all at the start, are repaired as well. */
    @Test
    void repairsErrorsAnywhere() {
        byte[] data = data();
        byte[] parityOnly = ReedSolomon.encode(data);
        byte[] burst = ReedSolomon.encode(data);
        for (int i = 0; i < ReedSolomon.MAX_ERRORS; i++) {
            parityOnly[ReedSolomon.LENGTH - 1 - i] ^= 0x5A;
            burst[i] ^= (byte) 0xFF;
        }
        assertArrayEquals(data, ReedSolomon.decode(parityOnly).orElseThrow());
        assertArrayEquals(data, ReedSolomon.decode(burst).orElseThrow());
    }

    /** Fail-closed: beyond the capacity the decoder says "no", never returns a guess. */
    @Test
    void refusesTooManyErrors() {
        for (int trial = 0; trial < 50; trial++) {
            byte[] damaged = damage(ReedSolomon.encode(data()), ReedSolomon.MAX_ERRORS + 1 + trial);
            assertEquals(Optional.empty(), ReedSolomon.decode(damaged), "trial " + trial);
        }
    }

    @Test
    void refusesWrongSizes() {
        assertEquals(Optional.empty(), ReedSolomon.decode(new byte[ReedSolomon.LENGTH - 1]));
        assertEquals(Optional.empty(), ReedSolomon.decode(null));
        assertThrows(IllegalArgumentException.class, () -> ReedSolomon.encode(new byte[10]));
    }

    /** Random noise is not taken for a codeword. */
    @Test
    void noiseIsNotACodeword() {
        for (int trial = 0; trial < 50; trial++) {
            byte[] noise = new byte[ReedSolomon.LENGTH];
            random.nextBytes(noise);
            assertTrue(ReedSolomon.decode(noise).isEmpty(), "trial " + trial);
        }
    }
}