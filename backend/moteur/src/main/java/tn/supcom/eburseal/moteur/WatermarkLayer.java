package tn.supcom.eburseal.moteur;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Objects;

/**
 * Task 2 (SR-DIM-02): the watermark of the institution, which proves WHO issued the page.
 *
 * <pre>
 *   pattern: {@value #BLOCKS} secret bits = HMAC-SHA256(institution key WATERMARK, label | n)
 *   write:   bit i of the pattern in block RESERVED + i of the secret order (CoefficientPair)
 *   read:    share of the blocks whose sign agrees with the expected pattern
 * </pre>
 *
 * The blocks come right after the seal's {@link SealLayer#RESERVED_BLOCKS} in the same order,
 * so the two layers never share a block.
 *
 * <p>Why a correlation and not a message: the reader already knows what to expect (the
 * institution is named in the seal), so it only has to answer "is THIS pattern here?".
 * Another key gives a pattern unrelated to the page: about half of the blocks agree by
 * chance, with a spread of 1.6 % for 1024 blocks. A genuine page agrees at about 99 %.
 * The thresholds sit far from both.
 */
public final class WatermarkLayer {

    /** Blocks used: one bit of the pattern each. */
    public static final int BLOCKS = 1024;
    /** From this share of agreeing blocks, the watermark is there. */
    static final double PRESENT_FROM = 0.75;
    /** Below this share, it is not: chance alone gives 0.50 (more than 6 spreads away). */
    static final double ABSENT_BELOW = 0.60;
    /** Separates this use of the key from any other. */
    private static final byte[] LABEL = "eburseal.watermark.v1".getBytes(StandardCharsets.US_ASCII);

    private WatermarkLayer() {
    }

    /** Hides the pattern of {@code key} in {@code page} (modified in place). */
    public static void write(LumaBlocks page, int[] order, byte[] key) throws GeneralSecurityException {
        Objects.requireNonNull(page, "page");
        if (!fits(page, order)) {
            throw new IllegalArgumentException("page too small to hold the watermark");
        }
        boolean[] pattern = pattern(key);
        for (int i = 0; i < BLOCKS; i++) {
            int block = order[SealLayer.RESERVED_BLOCKS + i];
            int bx = block % page.blocksX();
            int by = block / page.blocksX();
            page.setBlock(bx, by, CoefficientPair.write(page.block(bx, by), pattern[i], CoefficientPair.MARGIN));
        }
    }

    /** PRESENT if the pattern of {@code key} is in the page, ABSENT if not, UNREADABLE if no room. */
    public static MarkReading read(LumaBlocks page, int[] order, byte[] key) throws GeneralSecurityException {
        Objects.requireNonNull(page, "page");
        if (!fits(page, order)) {
            return MarkReading.UNREADABLE;
        }
        return decide(agreement(page, order, pattern(key)));
    }

    /** Share of the blocks (0 to 1) whose sign is the one the pattern expects. */
    static double agreement(LumaBlocks page, int[] order, boolean[] pattern) {
        double agree = 0;
        for (int i = 0; i < BLOCKS; i++) {
            int block = order[SealLayer.RESERVED_BLOCKS + i];
            double soft = CoefficientPair.read(page.block(block % page.blocksX(), block / page.blocksX()));
            if (soft == 0) {
                agree += 0.5;                               // no sign: counts as chance
            } else if ((soft > 0) == pattern[i]) {
                agree += 1;
            }
        }
        return agree / BLOCKS;
    }

    static MarkReading decide(double agreement) {
        if (agreement >= PRESENT_FROM) {
            return MarkReading.PRESENT;
        }
        return agreement < ABSENT_BELOW ? MarkReading.ABSENT : MarkReading.UNREADABLE;
    }

    /** The {@value #BLOCKS} secret bits of {@code key}: 256 bits per HMAC output. */
    static boolean[] pattern(byte[] key) throws GeneralSecurityException {
        Objects.requireNonNull(key, "key");
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));    // copies the key: the caller wipes its own
        boolean[] bits = new boolean[BLOCKS];
        for (int chunk = 0; chunk < BLOCKS / 256; chunk++) {
            mac.update(LABEL);
            byte[] out = mac.doFinal(ByteBuffer.allocate(4).putInt(chunk).array());
            for (int i = 0; i < 256; i++) {
                bits[chunk * 256 + i] = ((out[i / 8] >> (7 - i % 8)) & 1) == 1;
            }
        }
        return bits;
    }

    private static boolean fits(LumaBlocks page, int[] order) {
        Objects.requireNonNull(order, "order");
        return order.length == page.blocksX() * page.blocksY()
                && order.length >= SealLayer.RESERVED_BLOCKS + BLOCKS;
    }
}