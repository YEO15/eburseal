package tn.supcom.eburseal.moteur;

import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KeyedPermutationTest {

    static byte[] key(int value) {
        byte[] key = new byte[32];
        Arrays.fill(key, (byte) value);
        return key;
    }

    @Test
    void everyBlockAppearsExactlyOnce() throws Exception {
        int[] order = KeyedPermutation.shuffle(key(1), 135_780);   // an A4 page at 300 dpi
        int[] sorted = order.clone();
        Arrays.sort(sorted);
        for (int i = 0; i < sorted.length; i++) {
            assertEquals(i, sorted[i]);
        }
    }

    /** Writer and reader find the same blocks. */
    @Test
    void sameKeySameOrder() throws Exception {
        assertArrayEquals(KeyedPermutation.shuffle(key(1), 5000), KeyedPermutation.shuffle(key(1), 5000));
    }

    @Test
    void anotherKeyAnotherOrder() throws Exception {
        assertFalse(Arrays.equals(KeyedPermutation.shuffle(key(1), 5000), KeyedPermutation.shuffle(key(2), 5000)));
    }

    /** The order is really mixed: the first blocks are spread over the whole page. */
    @Test
    void theOrderIsSpreadOverThePage() throws Exception {
        int n = 100_000;
        int[] order = KeyedPermutation.shuffle(key(3), n);
        int inFirstHalf = 0;
        for (int i = 0; i < 10_000; i++) {
            if (order[i] < n / 2) {
                inFirstHalf++;
            }
        }
        assertTrue(inFirstHalf > 4_700 && inFirstHalf < 5_300, inFirstHalf + " of 10000");
    }

    @Test
    void refusesAnEmptyPage() {
        assertThrows(IllegalArgumentException.class, () -> KeyedPermutation.shuffle(key(1), 0));
    }
}