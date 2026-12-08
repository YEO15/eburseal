package tn.supcom.eburseal.moteur;

import java.util.Objects;

/**
 * Task 3, step 5: one bit in one 8x8 block, carried by the ORDER of two DCT coefficients of
 * the same frequency, (u=2, v=1) and (u=1, v=2).
 * Bit 1: the first is larger than the second by at least the margin; bit 0: the opposite.
 *
 * <p>Why a relation and not a value: JPEG and resizing change both coefficients of a pair in
 * almost the same way (same frequency), so their difference keeps its sign far better than
 * either value keeps its own. The prototype measured 0 % wrong bits after JPEG 75 with a
 * margin of 40, and 0.4 % after a 75 % resize with a margin of 32.
 *
 * <p>Writing moves each coefficient by half the missing gap, in opposite directions: the
 * smallest change that reaches the margin. A block already in the right order with the margin
 * is not changed at all. The DC coefficient (average brightness) is never touched.
 */
public final class CoefficientPair {

    /** Coefficient (u=2, v=1) in the layout of {@link Dct8x8}: coeffs[v * 8 + u]. */
    static final int FIRST = 1 * Dct8x8.N + 2;
    /** Coefficient (u=1, v=2). */
    static final int SECOND = 2 * Dct8x8.N + 1;
    /** Margin chosen with the prototype: PSNR 44 dB with 6 repetitions, robust to resizing. */
    public static final double MARGIN = 32;

    private CoefficientPair() {
    }

    /** A NEW block (luminance samples) carrying {@code bit}; the argument is not modified. */
    public static double[] write(double[] block, boolean bit, double margin) {
        Objects.requireNonNull(block, "block");
        if (!(margin > 0)) {
            throw new IllegalArgumentException("margin must be positive");
        }
        double[] coeffs = Dct8x8.forward(block);
        double sign = bit ? 1 : -1;
        double gap = sign * (coeffs[FIRST] - coeffs[SECOND]);
        if (gap >= margin) {
            return block.clone();                     // already right: nothing to hide
        }
        double move = (margin - gap) / 2;
        coeffs[FIRST] += sign * move;
        coeffs[SECOND] -= sign * move;
        return Dct8x8.inverse(coeffs);
    }

    /**
     * Soft reading: positive means bit 1, negative bit 0, and the size says how sure.
     * The repetition (step 6) adds the soft values of the copies of a bit before deciding,
     * so a clear copy outweighs a damaged one.
     */
    public static double read(double[] block) {
        double[] coeffs = Dct8x8.forward(block);
        return coeffs[FIRST] - coeffs[SECOND];
    }
}