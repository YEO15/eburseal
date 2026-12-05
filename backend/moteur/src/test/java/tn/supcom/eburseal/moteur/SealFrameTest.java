package tn.supcom.eburseal.moteur;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Optional;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntFunction;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SealFrameTest {

    private final Random random = new Random(7);

    private byte[] sealed(int length) {
        byte[] sealed = new byte[length];
        random.nextBytes(sealed);
        return sealed;
    }

    /** What the page gives back: codeword i of the frame. */
    private static IntFunction<byte[]> reader(byte[] frame) {
        return i -> Arrays.copyOfRange(frame, i * ReedSolomon.LENGTH, (i + 1) * ReedSolomon.LENGTH);
    }

    @Test
    void aUsualDiplomaTakesTwoCodewordsTheLargestFour() {
        assertEquals(2, SealFrame.codewords(163 + SealCipher.OVERHEAD));
        assertEquals(4, SealFrame.MAX_CODEWORDS);
        assertEquals(4 * ReedSolomon.LENGTH, SealFrame.encode(sealed(SealFrame.MAX_SEALED)).length);
    }

    @Test
    void roundTripForEverySize() {
        for (int length : new int[] {SealFrame.MIN_SEALED, 189, 190, 191, 300, SealFrame.MAX_SEALED}) {
            byte[] sealed = sealed(length);
            assertArrayEquals(sealed, SealFrame.decode(reader(SealFrame.encode(sealed))).orElseThrow(),
                    length + " bytes");
        }
    }

    /** The reader only asks for the codewords that exist: never reads past the seal. */
    @Test
    void readsOnlyTheCodewordsTheLengthAnnounces() {
        byte[] frame = SealFrame.encode(sealed(191));
        AtomicInteger asked = new AtomicInteger();
        IntFunction<byte[]> counting = i -> {
            asked.incrementAndGet();
            return reader(frame).apply(i);
        };
        SealFrame.decode(counting).orElseThrow();
        assertEquals(2, asked.get());
    }

    @Test
    void repairsDamageInEveryCodeword() {
        byte[] sealed = sealed(SealFrame.MAX_SEALED);
        byte[] frame = SealFrame.encode(sealed);
        for (int i = 0; i < frame.length; i += 9) {
            frame[i] ^= 0x33;                                   // 29 bytes per codeword
        }
        assertArrayEquals(sealed, SealFrame.decode(reader(frame)).orElseThrow());
    }

    @Test
    void refusesWhatCannotBeASeal() {
        byte[] frame = SealFrame.encode(sealed(100));
        byte[] ruined = frame.clone();
        for (int i = 0; i < 40; i++) {
            ruined[i] ^= 1;                                     // 40 errors: beyond repair
        }
        assertEquals(Optional.empty(), SealFrame.decode(reader(ruined)));
        assertEquals(Optional.empty(), SealFrame.decode(i -> new byte[ReedSolomon.LENGTH]));   // length 0
        assertThrows(IllegalArgumentException.class, () -> SealFrame.encode(new byte[SealFrame.MIN_SEALED - 1]));
        assertThrows(IllegalArgumentException.class, () -> SealFrame.encode(new byte[SealFrame.MAX_SEALED + 1]));
    }

    /** A valid codeword whose padding is not zero is not a seal of ours. */
    @Test
    void refusesNonZeroPadding() {
        byte[] data = new byte[ReedSolomon.DATA];
        data[1] = (byte) SealFrame.MIN_SEALED;                  // length 28, then padding
        data[ReedSolomon.DATA - 1] = 1;
        byte[] codeword = ReedSolomon.encode(data);
        assertEquals(Optional.empty(), SealFrame.decode(i -> codeword));
    }
}