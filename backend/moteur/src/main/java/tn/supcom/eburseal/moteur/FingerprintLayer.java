package tn.supcom.eburseal.moteur;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;
import java.util.Objects;
import java.util.Optional;

/**
 * Task 4 (SR-DIM-01, SR-DIM-06): the fingerprint of a copy, which says to WHOM a copy was given.
 *
 * <pre>
 *   write: copyId (64 bits) XOR mask -> each bit written {@value #REPEAT} times, one bit per block
 *   read:  per bit, the copies vote; the bit is the sign of their sum; the copy id is given only
 *          if the copies agree (a page without fingerprint, or another key, gives empty)
 * </pre>
 *
 * The mask is HMAC-SHA256(institution key FINGERPRINT, label): without the institution's key
 * the bits look random, so nobody can read the copy id or write a chosen one.
 * The blocks follow the seal and the watermark in the same secret order: no block is shared.
 */
public final class FingerprintLayer {

    /** Bits of a copy id (16 hex characters). */
    public static final int BITS = 64;
    /** Copies of each bit: 640 blocks, what is left on the smallest page the seal accepts. */
    public static final int REPEAT = 10;
    /** First block of the layer in the secret order. */
    static final int FIRST = SealLayer.RESERVED_BLOCKS + WatermarkLayer.BLOCKS;
    public static final int BLOCKS = BITS * REPEAT;
    /** Share of the copies that must agree with their bit, on average, to trust the reading. */
    static final double AGREEMENT = 0.85;
    private static final byte[] LABEL = "eburseal.fingerprint.v1".getBytes(StandardCharsets.US_ASCII);
    private static final HexFormat HEX = HexFormat.of();

    private FingerprintLayer() {
    }

    /** Hides {@code copyId} (16 lowercase hex characters) in {@code page} (modified in place). */
    public static void write(LumaBlocks page, int[] order, byte[] key, String copyId) throws GeneralSecurityException {
        Objects.requireNonNull(page, "page");
        if (!fits(page, order)) {
            throw new IllegalArgumentException("page too small to hold the fingerprint");
        }
        long bits = Long.parseUnsignedLong(Objects.requireNonNull(copyId, "copyId"), 16) ^ mask(key);
        for (int bit = 0; bit < BITS; bit++) {
            boolean value = ((bits >>> (BITS - 1 - bit)) & 1) == 1;
            for (int copy = 0; copy < REPEAT; copy++) {
                int block = order[FIRST + bit * REPEAT + copy];
                int bx = block % page.blocksX();
                int by = block / page.blocksX();
                page.setBlock(bx, by, CoefficientPair.write(page.block(bx, by), value, CoefficientPair.MARGIN));
            }
        }
    }

    /** The copy id hidden with {@code key}, or empty if the page has none, or none readable. */
    public static Optional<String> read(LumaBlocks page, int[] order, byte[] key) throws GeneralSecurityException {
        Objects.requireNonNull(page, "page");
        if (!fits(page, order)) {
            return Optional.empty();
        }
        long bits = 0;
        int agreeing = 0;
        for (int bit = 0; bit < BITS; bit++) {
            double[] soft = new double[REPEAT];
            double sum = 0;
            for (int copy = 0; copy < REPEAT; copy++) {
                int block = order[FIRST + bit * REPEAT + copy];
                soft[copy] = CoefficientPair.read(page.block(block % page.blocksX(), block / page.blocksX()));
                sum += soft[copy];
            }
            boolean value = sum > 0;
            for (double s : soft) {
                agreeing += (s > 0) == value && s != 0 ? 1 : 0;
            }
            bits = (bits << 1) | (value ? 1 : 0);
        }
        if ((double) agreeing / BLOCKS < AGREEMENT) {
            return Optional.empty();                           // noise, not a fingerprint
        }
        return Optional.of(HEX.toHexDigits(bits ^ mask(key)));
    }

    /** 64 secret bits of {@code key}: hides the copy id from anyone without the key. */
    static long mask(byte[] key) throws GeneralSecurityException {
        Objects.requireNonNull(key, "key");
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));    // copies the key: the caller wipes its own
        byte[] out = mac.doFinal(LABEL);
        long mask = 0;
        for (int i = 0; i < 8; i++) {
            mask = (mask << 8) | (out[i] & 0xFF);
        }
        return mask;
    }

    private static boolean fits(LumaBlocks page, int[] order) {
        Objects.requireNonNull(order, "order");
        return order.length == page.blocksX() * page.blocksY() && order.length >= FIRST + BLOCKS;
    }
}
