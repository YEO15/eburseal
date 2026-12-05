package tn.supcom.eburseal.moteur;

import java.util.Objects;

/**
 * Two-dimensional DCT-II on 8x8 blocks (the transform of JPEG) and its exact inverse.
 * Orthonormal scaling: the inverse is the transpose of the forward transform, so a round trip
 * gives the block back (up to floating-point rounding) and the energy of the block is preserved.
 *
 * <p>Layout: a block is {@code double[64]} in row-major order, {@code block[y * 8 + x]};
 * coefficients use the same layout, {@code coeffs[v * 8 + u]}, where {@code u} is the
 * horizontal and {@code v} the vertical frequency. {@code coeffs[0]} is the DC coefficient
 * (the average brightness of the block); the others are AC coefficients.
 *
 * <p>Pure computation: stateless, thread-safe, never modifies its argument.
 */
public final class Dct8x8 {

    /** Side of a block. */
    public static final int N = 8;
    /** Number of samples (and of coefficients) in a block. */
    public static final int SIZE = N * N;

    /** BASIS[u][x] = a(u) * cos((2x + 1) * u * pi / 16), with a(0) = sqrt(1/8), a(u > 0) = sqrt(2/8). */
    private static final double[][] BASIS = new double[N][N];

    static {
        for (int u = 0; u < N; u++) {
            double a = u == 0 ? Math.sqrt(1.0 / N) : Math.sqrt(2.0 / N);
            for (int x = 0; x < N; x++) {
                BASIS[u][x] = a * Math.cos((2 * x + 1) * u * Math.PI / (2 * N));
            }
        }
    }

    private Dct8x8() {
    }

    /** Spatial block (64 samples) to frequency coefficients (64 values). */
    public static double[] forward(double[] block) {
        check(block);
        double[] rows = new double[SIZE];
        for (int y = 0; y < N; y++) {                 // 1-D DCT of each row
            for (int u = 0; u < N; u++) {
                double sum = 0;
                for (int x = 0; x < N; x++) {
                    sum += BASIS[u][x] * block[y * N + x];
                }
                rows[y * N + u] = sum;
            }
        }
        double[] coeffs = new double[SIZE];
        for (int u = 0; u < N; u++) {                 // then of each column
            for (int v = 0; v < N; v++) {
                double sum = 0;
                for (int y = 0; y < N; y++) {
                    sum += BASIS[v][y] * rows[y * N + u];
                }
                coeffs[v * N + u] = sum;
            }
        }
        return coeffs;
    }

    /** Frequency coefficients (64 values) back to the spatial block (64 samples). */
    public static double[] inverse(double[] coeffs) {
        check(coeffs);
        double[] cols = new double[SIZE];
        for (int u = 0; u < N; u++) {                 // inverse 1-D DCT of each column
            for (int y = 0; y < N; y++) {
                double sum = 0;
                for (int v = 0; v < N; v++) {
                    sum += BASIS[v][y] * coeffs[v * N + u];
                }
                cols[y * N + u] = sum;
            }
        }
        double[] block = new double[SIZE];
        for (int y = 0; y < N; y++) {                 // then of each row
            for (int x = 0; x < N; x++) {
                double sum = 0;
                for (int u = 0; u < N; u++) {
                    sum += BASIS[u][x] * cols[y * N + u];
                }
                block[y * N + x] = sum;
            }
        }
        return block;
    }

    private static void check(double[] values) {
        Objects.requireNonNull(values, "values");
        if (values.length != SIZE) {
            throw new IllegalArgumentException("a block has exactly 64 values");
        }
    }
}