package tn.supcom.eburseal.moteur;

import java.util.Arrays;
import java.util.Optional;
import java.util.function.IntFunction;

/**
 * Task 3, step 4: the encrypted seal cut into Reed-Solomon codewords.
 *
 * <p>Data carried, before the parity: length L of the encrypted seal (2 bytes, big-endian),
 * the L bytes, then zeros up to a whole number of codewords. The length sits in codeword 0,
 * so the reader decodes codeword 0 first and then knows how many follow: a usual diploma
 * needs 2 codewords, the largest one {@value #MAX_CODEWORDS}. The page reserves room for
 * {@value #MAX_CODEWORDS}; a shorter seal leaves the rest of that room untouched (better PSNR).
 *
 * <p>Fail-closed: a codeword beyond repair, a length outside the possible range or a padding
 * byte that is not zero gives {@link Optional#empty()}.
 */
public final class SealFrame {

    /** Smallest encrypted seal: GCM overhead only. */
    static final int MIN_SEALED = SealCipher.OVERHEAD;
    /** Largest encrypted seal: the largest diploma plus the GCM overhead. */
    static final int MAX_SEALED = SealCodec.MAX_BYTES + SealCipher.OVERHEAD;
    private static final int HEADER = 2;
    public static final int MAX_CODEWORDS = codewords(MAX_SEALED);

    private SealFrame() {
    }

    /** Number of codewords needed for an encrypted seal of {@code length} bytes. */
    static int codewords(int length) {
        return Math.ceilDiv(HEADER + length, ReedSolomon.DATA);
    }

    /** The codewords, one after the other ({@code n * 255} bytes). */
    public static byte[] encode(byte[] sealed) {
        if (sealed.length < MIN_SEALED || sealed.length > MAX_SEALED) {
            throw new IllegalArgumentException("encrypted seal of unexpected size");
        }
        int n = codewords(sealed.length);
        byte[] data = new byte[n * ReedSolomon.DATA];          // zero padding included
        data[0] = (byte) (sealed.length >> 8);
        data[1] = (byte) sealed.length;
        System.arraycopy(sealed, 0, data, HEADER, sealed.length);
        byte[] out = new byte[n * ReedSolomon.LENGTH];
        for (int i = 0; i < n; i++) {
            byte[] part = Arrays.copyOfRange(data, i * ReedSolomon.DATA, (i + 1) * ReedSolomon.DATA);
            System.arraycopy(ReedSolomon.encode(part), 0, out, i * ReedSolomon.LENGTH, ReedSolomon.LENGTH);
        }
        return out;
    }

    /**
     * The encrypted seal, from the codewords read in the page. {@code read.apply(i)} gives the
     * 255 bytes read in the room of codeword {@code i}; it is only called for the codewords
     * the length says exist.
     */
    public static Optional<byte[]> decode(IntFunction<byte[]> read) {
        Optional<byte[]> first = ReedSolomon.decode(read.apply(0));
        if (first.isEmpty()) {
            return Optional.empty();
        }
        int length = ((first.get()[0] & 0xFF) << 8) | (first.get()[1] & 0xFF);
        if (length < MIN_SEALED || length > MAX_SEALED) {
            return Optional.empty();
        }
        int n = codewords(length);
        byte[] data = Arrays.copyOf(first.get(), n * ReedSolomon.DATA);
        for (int i = 1; i < n; i++) {
            Optional<byte[]> part = ReedSolomon.decode(read.apply(i));
            if (part.isEmpty()) {
                return Optional.empty();
            }
            System.arraycopy(part.get(), 0, data, i * ReedSolomon.DATA, ReedSolomon.DATA);
        }
        for (int i = HEADER + length; i < data.length; i++) {
            if (data[i] != 0) {
                return Optional.empty();                    // padding must be zeros
            }
        }
        return Optional.of(Arrays.copyOfRange(data, HEADER, HEADER + length));
    }
}