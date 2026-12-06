package tn.supcom.eburseal.moteur;

import tn.supcom.eburseal.commun.IssuedDiploma;
import tn.supcom.eburseal.commun.keys.PlatformKeys;
import tn.supcom.eburseal.commun.keys.PlatformPurpose;

import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;

/**
 * Task 3 (SR-DIM-02, SR-DIM-03): the seal layer, the signed diploma hidden in the page.
 *
 * <pre>
 *   write: diploma -> SealCodec (bytes) -> SealCipher (AES-GCM) -> SealFrame (RS codewords)
 *          -> each bit written {@value #REPEAT} times, one bit per block (CoefficientPair)
 *   read:  blocks -> sum of the {@value #REPEAT} soft values of each bit -> bytes
 *          -> SealFrame (RS repair) -> SealCipher (GCM check) -> SealCodec (strict parse)
 * </pre>
 *
 * The blocks are the first {@value #RESERVED_BLOCKS} of the page's secret order (see
 * {@link #order}); the next blocks of the same order are left to the other layers, so the
 * layers never share a block. A usual diploma uses only 2 codewords, i.e. half of that room.
 *
 * <p>The signature is NOT checked here: a seal that decrypts proves it was made by the
 * platform, not that the institution signed it; that is the job of the verifier (task 7).
 */
public final class SealLayer {

    /** Copies of each bit: chosen with the prototype (0 wrong byte after a 75 % resize). */
    public static final int REPEAT = 6;
    private static final int BITS_PER_CODEWORD = ReedSolomon.LENGTH * 8;
    /** Blocks kept for the seal: room for the largest one. */
    public static final int RESERVED_BLOCKS = SealFrame.MAX_CODEWORDS * BITS_PER_CODEWORD * REPEAT;

    private final SealCipher cipher;

    public SealLayer(PlatformKeys keys, SecureRandom random) {
        this.cipher = new SealCipher(Objects.requireNonNull(keys, "keys"), random);
    }

    /**
     * The secret order of all the blocks of {@code page}, from the platform key PLACEMENT.
     * The same page size always gives the same order, so the reader finds the writer's blocks.
     */
    public static int[] order(PlatformKeys keys, LumaBlocks page) throws GeneralSecurityException {
        byte[] key = keys.derive(PlatformPurpose.PLACEMENT, 32);
        try {
            return KeyedPermutation.shuffle(key, page.blocksX() * page.blocksY());
        } finally {
            Arrays.fill(key, (byte) 0);
        }
    }

    /** Hides {@code diploma} in {@code page} (modified in place). */
    public void write(LumaBlocks page, int[] order, IssuedDiploma diploma)
            throws GeneralSecurityException, InterruptedException {
        write(page, order, diploma, null);
    }

    /** Hides {@code diploma} and the {@code nameCheck} of its page (version 2 seal). */
    public void write(LumaBlocks page, int[] order, IssuedDiploma diploma, byte[] nameCheck)
            throws GeneralSecurityException, InterruptedException {
        checkRoom(page, order);
        byte[] frame = SealFrame.encode(cipher.encrypt(SealCodec.encode(diploma, nameCheck)));
        for (int bit = 0; bit < frame.length * 8; bit++) {
            if (bit % BITS_PER_CODEWORD == 0 && Thread.interrupted()) {
                throw new InterruptedException();
            }
            boolean value = ((frame[bit / 8] >> (7 - bit % 8)) & 1) == 1;    // most significant first
            for (int copy = 0; copy < REPEAT; copy++) {
                int block = order[bit * REPEAT + copy];
                int bx = block % page.blocksX();
                int by = block / page.blocksX();
                page.setBlock(bx, by, CoefficientPair.write(page.block(bx, by), value, CoefficientPair.MARGIN));
            }
        }
    }

    /**
     * The diploma hidden in {@code page}, or empty if there is none, if it is damaged beyond
     * repair or if it was not made with this platform's keys. A broken server throws.
     */
    public Optional<IssuedDiploma> read(LumaBlocks page, int[] order)
            throws GeneralSecurityException, InterruptedException {
        return readContent(page, order).map(SealCodec.Content::diploma);
    }

    /** The diploma and, for a version 2 seal, the name check. */
    public Optional<SealCodec.Content> readContent(LumaBlocks page, int[] order)
            throws GeneralSecurityException, InterruptedException {
        if (order.length < RESERVED_BLOCKS || order.length != page.blocksX() * page.blocksY()) {
            return Optional.empty();                    // too small to hold a seal
        }
        boolean[] interrupted = {false};
        Optional<byte[]> sealed = SealFrame.decode(codeword -> {
            if (Thread.interrupted()) {
                interrupted[0] = true;
                return new byte[ReedSolomon.LENGTH];     // stops the decoding: not a codeword
            }
            return readCodeword(page, order, codeword);
        });
        if (interrupted[0]) {
            throw new InterruptedException();
        }
        if (sealed.isEmpty()) {
            return Optional.empty();
        }
        Optional<byte[]> plain = cipher.decrypt(sealed.get());
        return plain.isEmpty() ? Optional.empty() : SealCodec.decodeContent(plain.get());
    }

    /** The 255 bytes of codeword {@code index}: each bit is the sign of its summed copies. */
    private static byte[] readCodeword(LumaBlocks page, int[] order, int index) {
        byte[] bytes = new byte[ReedSolomon.LENGTH];
        for (int i = 0; i < BITS_PER_CODEWORD; i++) {
            int bit = index * BITS_PER_CODEWORD + i;
            double sum = 0;
            for (int copy = 0; copy < REPEAT; copy++) {
                int block = order[bit * REPEAT + copy];
                sum += CoefficientPair.read(page.block(block % page.blocksX(), block / page.blocksX()));
            }
            if (sum > 0) {
                bytes[i / 8] |= (byte) (0x80 >> (i % 8));
            }
        }
        return bytes;
    }

    private static void checkRoom(LumaBlocks page, int[] order) {
        if (order.length != page.blocksX() * page.blocksY()) {
            throw new IllegalArgumentException("the order does not match the page");
        }
        if (order.length < RESERVED_BLOCKS) {
            throw new IllegalArgumentException("page too small to hold the seal");
        }
    }
}