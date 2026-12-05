package tn.supcom.eburseal.moteur;

import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CoefficientPairTest {

    private final Random random = new Random(11);

    /** A light textured block, like the security background (around 230). */
    private double[] background() {
        double[] block = new double[Dct8x8.SIZE];
        for (int i = 0; i < block.length; i++) {
            block[i] = 230 + 6 * Math.sin(i * 0.7) + random.nextGaussian() * 2;
        }
        return block;
    }

    /** What the page really stores: whole numbers from 0 to 255. */
    private static double[] asPixels(double[] block) {
        double[] pixels = new double[block.length];
        for (int i = 0; i < block.length; i++) {
            pixels[i] = Math.max(0, Math.min(255, Math.round(block[i])));
        }
        return pixels;
    }

    @Test
    void bothBitsAreReadBackWithTheMargin() {
        for (int trial = 0; trial < 200; trial++) {
            boolean bit = random.nextBoolean();
            double soft = CoefficientPair.read(CoefficientPair.write(background(), bit, CoefficientPair.MARGIN));
            double gap = bit ? soft : -soft;           // at least the margin, more if it already was
            assertTrue(gap >= CoefficientPair.MARGIN - 1e-9, "gap " + gap);
        }
    }

    /** Rounding to whole pixel values does not flip the bit: the margin absorbs it. */
    @Test
    void survivesRoundingToPixels() {
        for (int trial = 0; trial < 200; trial++) {
            boolean bit = random.nextBoolean();
            double soft = CoefficientPair.read(asPixels(CoefficientPair.write(background(), bit, CoefficientPair.MARGIN)));
            assertTrue(bit ? soft > CoefficientPair.MARGIN - 4 : soft < -CoefficientPair.MARGIN + 4, "soft " + soft);
        }
    }

    /** Smallest change: only the two coefficients move, the brightness (DC) stays the same. */
    @Test
    void onlyThePairChanges() {
        double[] block = background();
        double[] before = Dct8x8.forward(block);
        double[] after = Dct8x8.forward(CoefficientPair.write(block, true, CoefficientPair.MARGIN));
        for (int i = 0; i < Dct8x8.SIZE; i++) {
            if (i != CoefficientPair.FIRST && i != CoefficientPair.SECOND) {
                assertEquals(before[i], after[i], 1e-9);
            }
        }
        assertEquals(before[CoefficientPair.FIRST] + before[CoefficientPair.SECOND],
                after[CoefficientPair.FIRST] + after[CoefficientPair.SECOND], 1e-9);
    }

    /** A block that already carries the bit is returned unchanged. */
    @Test
    void aBlockAlreadyRightIsNotTouched() {
        double[] block = CoefficientPair.write(background(), false, 50);
        assertArrayEquals(block, CoefficientPair.write(block, false, CoefficientPair.MARGIN), 0);
    }

    /** The caller's block is never modified. */
    @Test
    void theArgumentIsNotModified() {
        double[] block = background();
        double[] copy = block.clone();
        CoefficientPair.write(block, true, CoefficientPair.MARGIN);
        assertArrayEquals(copy, block, 0);
    }

    @Test
    void refusesABadMargin() {
        assertThrows(IllegalArgumentException.class, () -> CoefficientPair.write(background(), true, 0));
        assertThrows(IllegalArgumentException.class, () -> CoefficientPair.write(background(), true, Double.NaN));
    }
}