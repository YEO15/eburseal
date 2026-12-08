package tn.supcom.eburseal.moteur;

import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FingerprintLayerTest {

    static final byte[] SUPCOM = WatermarkLayerTest.key(7);
    static final byte[] ESATIC = WatermarkLayerTest.key(8);
    static final String COPY = "9f86d081884c7d65";

    static DocumentImage marked(String copyId) throws Exception {
        LumaBlocks blocks = LumaBlocks.of(SealLayerTest.page());
        FingerprintLayer.write(blocks, SealLayer.order(WatermarkLayerTest.PLATFORM, blocks), SUPCOM, copyId);
        return blocks.toImage();
    }

    static Optional<String> read(DocumentImage image, byte[] key) throws Exception {
        LumaBlocks blocks = LumaBlocks.of(image);
        return FingerprintLayer.read(blocks, SealLayer.order(WatermarkLayerTest.PLATFORM, blocks), key);
    }

    @Test
    void theCopyIdIsReadBack() throws Exception {
        assertEquals(Optional.of(COPY), read(marked(COPY), SUPCOM));
        assertEquals(Optional.of("0000000000000000"), read(marked("0000000000000000"), SUPCOM));
        assertEquals(Optional.of("ffffffffffffffff"), read(marked("ffffffffffffffff"), SUPCOM));
    }

    @Test
    void survivesJpegAndResizing() throws Exception {
        DocumentImage page = marked(COPY);
        assertEquals(Optional.of(COPY), read(SealLayerTest.jpeg(page, 0.75f), SUPCOM));
        assertEquals(Optional.of(COPY), read(SealLayerTest.resized(page, 0.75), SUPCOM));
    }

    /** Another key gives another id (the mask differs): the copy id is useless without the key. */
    @Test
    void anotherKeyDoesNotGiveTheCopyId() throws Exception {
        assertNotEquals(Optional.of(COPY), read(marked(COPY), ESATIC));
    }

    /** A page that was never fingerprinted: nothing, never an invented copy id. */
    @Test
    void anUnmarkedPageGivesNothing() throws Exception {
        assertEquals(Optional.empty(), read(SealLayerTest.page(), SUPCOM));
    }

    @Test
    void theLayersDoNotOverlap() {
        assertEquals(SealLayer.RESERVED_BLOCKS + WatermarkLayer.BLOCKS, FingerprintLayer.FIRST);
        assertTrue(FingerprintLayer.FIRST + FingerprintLayer.BLOCKS <= 225 * 225, "fits the 1800 x 1800 test page");
    }

    @Test
    void aPageTooSmallIsRefused() throws Exception {
        LumaBlocks small = LumaBlocks.of(new DocumentImage(new BufferedImage(600, 600, BufferedImage.TYPE_INT_RGB)));
        int[] order = SealLayer.order(WatermarkLayerTest.PLATFORM, small);
        assertEquals(Optional.empty(), FingerprintLayer.read(small, order, SUPCOM));
        assertThrows(IllegalArgumentException.class, () -> FingerprintLayer.write(small, order, SUPCOM, COPY));
    }
}
