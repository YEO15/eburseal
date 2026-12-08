package tn.supcom.eburseal.moteur;

import org.junit.jupiter.api.Test;
import tn.supcom.eburseal.commun.keys.PlatformKeys;

import java.awt.image.BufferedImage;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WatermarkLayerTest {

    static final PlatformKeys PLATFORM = SealLayerTest.keys(1);
    static final byte[] SUPCOM = key(7);
    static final byte[] ESATIC = key(8);

    static byte[] key(int seed) {
        byte[] key = new byte[32];
        Arrays.fill(key, (byte) seed);
        return key;
    }

    static DocumentImage marked(byte[] key) throws Exception {
        LumaBlocks blocks = LumaBlocks.of(SealLayerTest.page());
        WatermarkLayer.write(blocks, SealLayer.order(PLATFORM, blocks), key);
        return blocks.toImage();
    }

    static MarkReading read(DocumentImage image, byte[] key) throws Exception {
        LumaBlocks blocks = LumaBlocks.of(image);
        return WatermarkLayer.read(blocks, SealLayer.order(PLATFORM, blocks), key);
    }

    @Test
    void theInstitutionFindsItsOwnWatermark() throws Exception {
        assertEquals(MarkReading.PRESENT, read(marked(SUPCOM), SUPCOM));
    }

    /** Another institution's key, or a page never marked: ABSENT, never PRESENT. */
    @Test
    void anotherKeyOrAnUnmarkedPageIsAbsent() throws Exception {
        assertEquals(MarkReading.ABSENT, read(marked(SUPCOM), ESATIC));
        assertEquals(MarkReading.ABSENT, read(SealLayerTest.page(), SUPCOM));
    }

    @Test
    void survivesJpegAndResizing() throws Exception {
        DocumentImage page = marked(SUPCOM);
        assertEquals(MarkReading.PRESENT, read(SealLayerTest.jpeg(page, 0.75f), SUPCOM));
        assertEquals(MarkReading.PRESENT, read(SealLayerTest.resized(page, 0.75), SUPCOM));
    }

    /** The pattern depends only on the key, and differs between keys. */
    @Test
    void thePatternIsFixedByTheKey() throws Exception {
        boolean[] pattern = WatermarkLayer.pattern(SUPCOM);
        assertTrue(Arrays.equals(pattern, WatermarkLayer.pattern(key(7))));
        assertFalse(Arrays.equals(pattern, WatermarkLayer.pattern(ESATIC)));
        int ones = 0;
        for (boolean bit : pattern) {
            ones += bit ? 1 : 0;
        }
        assertTrue(ones > 400 && ones < 624, "about half of the bits are 1: " + ones);
    }

    @Test
    void theThresholdsLeaveAGreyZone() {
        assertEquals(MarkReading.PRESENT, WatermarkLayer.decide(0.99));
        assertEquals(MarkReading.UNREADABLE, WatermarkLayer.decide(0.68));
        assertEquals(MarkReading.ABSENT, WatermarkLayer.decide(0.50));
    }

    @Test
    void aPageTooSmallIsUnreadableAndCannotBeMarked() throws Exception {
        LumaBlocks small = LumaBlocks.of(new DocumentImage(new BufferedImage(600, 600, BufferedImage.TYPE_INT_RGB)));
        int[] order = SealLayer.order(PLATFORM, small);
        assertEquals(MarkReading.UNREADABLE, WatermarkLayer.read(small, order, SUPCOM));
        assertThrows(IllegalArgumentException.class, () -> WatermarkLayer.write(small, order, SUPCOM));
    }
}