package tn.supcom.eburseal.moteur;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Dct8x8Test {

    private static final double EPS = 1e-9;

    /** Task 1: DCT then inverse DCT gives the block back ("no visible loss": no loss at all). */
    @Test
    void roundTripGivesTheBlockBack() {
        Random random = new Random(42);
        for (int i = 0; i < 1_000; i++) {
            double[] block = new double[64];
            for (int k = 0; k < 64; k++) {
                block[k] = random.nextInt(256);          // any 8-bit luminance
            }
            assertArrayEquals(block, Dct8x8.inverse(Dct8x8.forward(block)), EPS);
        }
    }

    /** A flat block has only a DC coefficient: 64 * 128 / 8 = 1024, every AC coefficient is 0. */
    @Test
    void flatBlockHasOnlyItsDcCoefficient() {
        double[] flat = new double[64];
        Arrays.fill(flat, 128);
        double[] coeffs = Dct8x8.forward(flat);
        assertEquals(1024, coeffs[0], EPS);
        for (int k = 1; k < 64; k++) {
            assertEquals(0, coeffs[k], EPS);
        }
    }

    /** Orthonormal: the energy (sum of squares) is the same in both domains (Parseval). */
    @Test
    void energyIsPreserved() {
        Random random = new Random(7);
        double[] block = new double[64];
        for (int k = 0; k < 64; k++) {
            block[k] = random.nextInt(256);
        }
        double[] coeffs = Dct8x8.forward(block);
        assertEquals(sumOfSquares(block), sumOfSquares(coeffs), 1e-6);
    }

    /** Changing ONE coefficient changes the block a little everywhere: how a mark stays invisible. */
    @Test
    void oneCoefficientSpreadsOverTheWholeBlock() {
        double[] coeffs = new double[64];
        coeffs[9] = 8;                                   // u = 1, v = 1: a low AC frequency
        double[] block = Dct8x8.inverse(coeffs);
        for (double sample : block) {
            assertTrue(Math.abs(sample) < 2, "small change on every pixel");
        }
    }

    @Test
    void refusesAnythingButSixtyFourValues() {
        assertThrows(IllegalArgumentException.class, () -> Dct8x8.forward(new double[63]));
        assertThrows(IllegalArgumentException.class, () -> Dct8x8.inverse(new double[65]));
        assertThrows(NullPointerException.class, () -> Dct8x8.forward(null));
    }

    @Test
    void neverModifiesItsArgument() {
        double[] block = new double[64];
        block[5] = 200;
        double[] copy = block.clone();
        Dct8x8.forward(block);
        assertArrayEquals(copy, block);
    }

    private static double sumOfSquares(double[] values) {
        double sum = 0;
        for (double value : values) {
            sum += value * value;
        }
        return sum;
    }
}