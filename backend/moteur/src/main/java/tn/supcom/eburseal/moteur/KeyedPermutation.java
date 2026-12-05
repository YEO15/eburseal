package tn.supcom.eburseal.moteur;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;

/**
 * Task 3, step 4: the secret order of the 8x8 blocks (SR-DIM-01). The same key and the same
 * number of blocks always give the same order, so the reader finds the blocks the writer used;
 * without the key, the marked blocks look like any others.
 *
 * <p>Random source: HMAC-SHA256(key, label | counter), a pseudo-random function, so the order
 * is the same on every JVM (unlike {@code SecureRandom} with a seed). Shuffle: Fisher-Yates,
 * with rejection sampling so every order is equally likely (no modulo bias).
 */
public final class KeyedPermutation {

    /** Separates this use of the key from any other. */
    private static final byte[] LABEL = "eburseal.placement.v1".getBytes(StandardCharsets.US_ASCII);

    private final Mac mac;
    private final ByteBuffer buffer = ByteBuffer.allocate(32);
    private long counter;

    private KeyedPermutation(byte[] key) throws GeneralSecurityException {
        mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));    // copies the key: the caller wipes its own
        buffer.position(buffer.limit());                    // empty: the first call fills it
    }

    /** The numbers 0..n-1 in the secret order of {@code key}. */
    public static int[] shuffle(byte[] key, int n) throws GeneralSecurityException {
        if (n < 1) {
            throw new IllegalArgumentException("n must be positive");
        }
        KeyedPermutation random = new KeyedPermutation(key);
        int[] order = new int[n];
        for (int i = 0; i < n; i++) {
            order[i] = i;
        }
        for (int i = n - 1; i > 0; i--) {                   // Fisher-Yates
            int j = random.below(i + 1);
            int swap = order[i];
            order[i] = order[j];
            order[j] = swap;
        }
        return order;
    }

    /** Uniform in 0..bound-1. */
    private int below(int bound) {
        long range = 1L << 32;
        long limit = range - range % bound;                  // largest multiple of bound
        long value;
        do {
            value = nextInt() & 0xFFFFFFFFL;
        } while (value >= limit);                            // rejected: would bias small values
        return (int) (value % bound);
    }

    private int nextInt() {
        if (!buffer.hasRemaining()) {
            mac.update(LABEL);
            mac.update(ByteBuffer.allocate(8).putLong(counter++).array());
            buffer.clear();
            buffer.put(mac.doFinal());
            buffer.flip();
        }
        return buffer.getInt();
    }
}