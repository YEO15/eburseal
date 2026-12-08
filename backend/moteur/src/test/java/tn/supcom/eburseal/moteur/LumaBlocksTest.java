package tn.supcom.eburseal.moteur;

import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LumaBlocksTest {

    /** A 260 x 300 page of random colours: neither side is a multiple of 8. */
    private static DocumentImage randomPage(long seed) {
        Random random = new Random(seed);
        BufferedImage pixels = new BufferedImage(260, 300, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < pixels.getHeight(); y++) {
            for (int x = 0; x < pixels.getWidth(); x++) {
                pixels.setRGB(x, y, random.nextInt(0x1000000));
            }
        }
        return new DocumentImage(pixels);
    }

    @Test
    void countsOnlyWholeBlocks() {
        LumaBlocks blocks = LumaBlocks.of(randomPage(1));
        assertEquals(32, blocks.blocksX());               // 260 / 8 = 32 (4 columns left over)
        assertEquals(37, blocks.blocksY());               // 300 / 8 = 37 (4 rows left over)
    }

    /** Task 1: page -> blocks -> DCT -> inverse DCT -> page, with no change: identical page. */
    @Test
    void untouchedRoundTripGivesThePageBack() {
        DocumentImage page = randomPage(2);
        LumaBlocks blocks = LumaBlocks.of(page);
        for (int by = 0; by < blocks.blocksY(); by++) {
            for (int bx = 0; bx < blocks.blocksX(); bx++) {
                blocks.setBlock(bx, by, Dct8x8.inverse(Dct8x8.forward(blocks.block(bx, by))));
            }
        }
        assertEquals(Double.POSITIVE_INFINITY, Psnr.of(page, blocks.toImage()));
    }

    /** A small change of one AC coefficient in every block stays far above 40 dB (invisible). */
    @Test
    void smallCoefficientChangeIsInvisible() {
        DocumentImage page = randomPage(3);
        LumaBlocks blocks = LumaBlocks.of(page);
        for (int by = 0; by < blocks.blocksY(); by++) {
            for (int bx = 0; bx < blocks.blocksX(); bx++) {
                double[] coeffs = Dct8x8.forward(blocks.block(bx, by));
                coeffs[9] += 4;                           // u = 1, v = 1
                blocks.setBlock(bx, by, Dct8x8.inverse(coeffs));
            }
        }
        double psnr = Psnr.of(page, blocks.toImage());
        assertTrue(psnr >= Psnr.MIN_INVISIBLE_DB, "PSNR " + psnr + " dB");
    }

    /** Only the brightness moves: R, G and B of a pixel are shifted by the same amount. */
    @Test
    void colourIsKept() {
        BufferedImage pixels = new BufferedImage(256, 256, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < 256; y++) {
            for (int x = 0; x < 256; x++) {
                pixels.setRGB(x, y, 0x804020);              // R 128, G 64, B 32
            }
        }
        LumaBlocks blocks = LumaBlocks.of(new DocumentImage(pixels));
        double[] block = blocks.block(0, 0);
        for (int k = 0; k < block.length; k++) {
            block[k] += 10;
        }
        blocks.setBlock(0, 0, block);
        int rgb = blocks.toImage().pixels().getRGB(3, 3);
        assertEquals(138, (rgb >> 16) & 0xFF);
        assertEquals(74, (rgb >> 8) & 0xFF);
        assertEquals(42, rgb & 0xFF);
        assertEquals(0x804020, blocks.toImage().pixels().getRGB(8, 8) & 0xFFFFFF, "other blocks untouched");
    }

    @Test
    void neverModifiesTheOriginalPage() {
        DocumentImage page = randomPage(4);
        int before = page.pixels().getRGB(10, 10);
        LumaBlocks blocks = LumaBlocks.of(page);
        double[] block = blocks.block(1, 1);
        block[0] += 50;
        blocks.setBlock(1, 1, block);
        blocks.toImage();
        assertEquals(before, page.pixels().getRGB(10, 10));
    }

    @Test
    void blockReturnsACopy() {
        LumaBlocks blocks = LumaBlocks.of(randomPage(5));
        double[] first = blocks.block(0, 0);
        first[0] = -1;
        assertNotEquals(-1, blocks.block(0, 0)[0], "changing the copy does not change the page");
    }

    @Test
    void refusesBlocksOutsideThePage() {
        LumaBlocks blocks = LumaBlocks.of(randomPage(6));
        assertThrows(IndexOutOfBoundsException.class, () -> blocks.block(32, 0));
        assertThrows(IndexOutOfBoundsException.class, () -> blocks.block(0, -1));
        assertThrows(IllegalArgumentException.class, () -> blocks.setBlock(0, 0, new double[10]));
    }
}