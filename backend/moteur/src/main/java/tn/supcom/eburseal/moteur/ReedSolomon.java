package tn.supcom.eburseal.moteur;

import java.util.Arrays;
import java.util.Optional;

/**
 * Task 3, step 3: Reed-Solomon RS(255,191) over GF(256), the error-correcting code of the seal.
 * Each codeword carries {@value #DATA} data bytes and {@value #PARITY} parity bytes, and
 * repairs up to {@value #MAX_ERRORS} wrong bytes anywhere in its {@value #LENGTH} bytes.
 * The prototype measured at most 1 wrong byte per codeword after JPEG and a 75 % resize,
 * so the margin is large.
 *
 * <p>Field: polynomial x^8+x^4+x^3+x^2+1 (0x11D), generator alpha = 2, roots alpha^0..alpha^63.
 * Decoding: syndromes, Berlekamp-Massey (error locator), Chien search (positions),
 * Forney (values), then a second syndrome check. Fail-closed: too many errors gives
 * {@link Optional#empty()}; the rare codeword "repaired" into a wrong one is then refused by
 * the GCM tag of {@link SealCipher}.
 */
public final class ReedSolomon {

    public static final int LENGTH = 255;
    public static final int PARITY = 64;
    public static final int DATA = LENGTH - PARITY;
    public static final int MAX_ERRORS = PARITY / 2;

    private static final int[] EXP = new int[512];
    private static final int[] LOG = new int[256];
    /** Generator polynomial, highest degree first, degree {@value #PARITY}. */
    private static final int[] GENERATOR;

    static {
        int x = 1;
        for (int i = 0; i < 255; i++) {
            EXP[i] = x;
            LOG[x] = i;
            x <<= 1;
            if (x > 0xFF) {
                x ^= 0x11D;
            }
        }
        for (int i = 255; i < 512; i++) {
            EXP[i] = EXP[i - 255];                    // no modulo needed in mul()
        }
        int[] g = {1};
        for (int i = 0; i < PARITY; i++) {
            g = multiply(g, new int[] {1, EXP[i]});   // g(x) = product of (x - alpha^i)
        }
        GENERATOR = g;
    }

    private ReedSolomon() {
    }

    /** {@value #DATA} bytes in, {@value #LENGTH} out: the data unchanged, then the parity. */
    public static byte[] encode(byte[] data) {
        if (data.length != DATA) {
            throw new IllegalArgumentException("a codeword carries exactly " + DATA + " bytes");
        }
        int[] remainder = new int[PARITY];            // data * x^64 mod g(x)
        for (byte b : data) {
            int factor = (b & 0xFF) ^ remainder[0];
            System.arraycopy(remainder, 1, remainder, 0, PARITY - 1);
            remainder[PARITY - 1] = 0;
            if (factor != 0) {
                for (int j = 0; j < PARITY; j++) {
                    remainder[j] ^= mul(GENERATOR[j + 1], factor);
                }
            }
        }
        byte[] codeword = Arrays.copyOf(data, LENGTH);
        for (int j = 0; j < PARITY; j++) {
            codeword[DATA + j] = (byte) remainder[j];
        }
        return codeword;
    }

    /** The {@value #DATA} data bytes, repaired; empty if more than {@value #MAX_ERRORS} are wrong. */
    public static Optional<byte[]> decode(byte[] received) {
        if (received == null || received.length != LENGTH) {
            return Optional.empty();
        }
        int[] c = new int[LENGTH];
        for (int i = 0; i < LENGTH; i++) {
            c[i] = received[i] & 0xFF;
        }
        int[] s = syndromes(c);
        if (allZero(s)) {
            return Optional.of(Arrays.copyOf(received, DATA));   // nothing to repair
        }
        int[] locator = berlekampMassey(s);
        int errors = locator.length - 1;
        if (errors > MAX_ERRORS) {
            return Optional.empty();
        }
        // Omega(x) = S(x) * Lambda(x) mod x^64 (lowest degree first)
        int[] omega = new int[PARITY];
        for (int i = 0; i < PARITY; i++) {
            for (int j = 0; j <= errors && j <= i; j++) {
                omega[i] ^= mul(s[i - j], locator[j]);
            }
        }
        int found = 0;
        for (int degree = 0; degree < LENGTH; degree++) {
            int inverse = EXP[(255 - degree) % 255];  // X^-1 with X = alpha^degree
            if (eval(locator, inverse) != 0) {
                continue;                            // Chien search: not an error position
            }
            int derivative = 0;                       // Lambda'(X^-1): odd terms only
            for (int i = 1; i <= errors; i += 2) {
                derivative ^= mul(locator[i], pow(inverse, i - 1));
            }
            if (derivative == 0) {
                return Optional.empty();
            }
            int magnitude = mul(EXP[degree], div(eval(omega, inverse), derivative));   // Forney
            c[LENGTH - 1 - degree] ^= magnitude;
            found++;
        }
        if (found != errors || !allZero(syndromes(c))) {
            return Optional.empty();                  // not a repairable codeword
        }
        byte[] data = new byte[DATA];
        for (int i = 0; i < DATA; i++) {
            data[i] = (byte) c[i];
        }
        return Optional.of(data);
    }

    /** S_j = c(alpha^j), first byte = highest degree. */
    private static int[] syndromes(int[] c) {
        int[] s = new int[PARITY];
        for (int j = 0; j < PARITY; j++) {
            int value = 0;
            for (int b : c) {
                value = mul(value, EXP[j]) ^ b;       // Horner
            }
            s[j] = value;
        }
        return s;
    }

    /** Error locator Lambda(x), lowest degree first, Lambda(0) = 1. */
    private static int[] berlekampMassey(int[] s) {
        int[] current = new int[PARITY + 1];
        int[] previous = new int[PARITY + 1];
        current[0] = 1;
        previous[0] = 1;
        int length = 0;
        int shift = 1;
        int lastDiscrepancy = 1;
        for (int n = 0; n < PARITY; n++) {
            int d = s[n];
            for (int i = 1; i <= length; i++) {
                d ^= mul(current[i], s[n - i]);
            }
            if (d == 0) {
                shift++;
                continue;
            }
            int[] saved = current.clone();
            int factor = div(d, lastDiscrepancy);
            for (int i = 0; i + shift <= PARITY; i++) {
                current[i + shift] ^= mul(factor, previous[i]);
            }
            if (2 * length <= n) {
                length = n + 1 - length;
                previous = saved;
                lastDiscrepancy = d;
                shift = 1;
            } else {
                shift++;
            }
        }
        return Arrays.copyOf(current, length + 1);
    }

    /** Polynomial value, lowest degree first. */
    private static int eval(int[] poly, int x) {
        int value = 0;
        for (int i = poly.length - 1; i >= 0; i--) {
            value = mul(value, x) ^ poly[i];
        }
        return value;
    }

    /** Product of two polynomials, highest degree first. */
    private static int[] multiply(int[] a, int[] b) {
        int[] out = new int[a.length + b.length - 1];
        for (int i = 0; i < a.length; i++) {
            for (int j = 0; j < b.length; j++) {
                out[i + j] ^= mul(a[i], b[j]);
            }
        }
        return out;
    }

    private static boolean allZero(int[] values) {
        for (int v : values) {
            if (v != 0) {
                return false;
            }
        }
        return true;
    }

    private static int mul(int a, int b) {
        return a == 0 || b == 0 ? 0 : EXP[LOG[a] + LOG[b]];
    }

    private static int div(int a, int b) {
        return a == 0 ? 0 : EXP[LOG[a] + 255 - LOG[b]];
    }

    private static int pow(int a, int n) {
        return n == 0 ? 1 : a == 0 ? 0 : EXP[(LOG[a] * n) % 255];
    }
}