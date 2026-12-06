package tn.supcom.eburseal.moteur;

import org.junit.jupiter.api.Test;
import tn.supcom.eburseal.commun.IssuedDiploma;
import tn.supcom.eburseal.commun.keys.PlatformKeys;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** End to end on a real page: seal, then JPEG and resizing, then read. */
class SealLayerTest {

    /** 1800 x 1800 pixels = 50 625 blocks: just enough room for the largest seal. */
    static final int SIDE = 1800;

    static final IssuedDiploma DIPLOMA = SealCodecTest.DIPLOMA;

    /** Test keys only: each purpose gets a different fixed byte. */
    static PlatformKeys keys(int seed) {
        return (purpose, length) -> {
            byte[] key = new byte[length];
            Arrays.fill(key, (byte) (seed + purpose.ordinal()));
            return key;
        };
    }

    /** A diploma-like page: light textured security background, dark text, a black square. */
    static DocumentImage page() {
        BufferedImage image = new BufferedImage(SIDE, SIDE, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < SIDE; y++) {
            for (int x = 0; x < SIDE; x++) {
                int v = (int) (232 + 6 * Math.sin(x / 9.0 + Math.sin(y / 40.0) * 3) + 5 * Math.sin(y / 11.0 + x / 57.0));
                image.setRGB(x, y, new Color(v, v - 2, v - 6).getRGB());
            }
        }
        Graphics2D g = image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(new Color(25, 25, 35));
        g.setFont(new Font(Font.SERIF, Font.PLAIN, 60));
        String[] lines = {"REPUBLIQUE DE COTE D'IVOIRE", "DIPLOME D'INGENIEUR", "Licence en Informatique", "Delivre le 15 juillet 2026"};
        for (int i = 0; i < lines.length; i++) {
            g.drawString(lines[i], 150, 300 + i * 250);
        }
        g.fillRect(SIDE - 450, SIDE - 450, 300, 300);         // where the QR code goes
        g.dispose();
        return new DocumentImage(image);
    }

    static DocumentImage seal(DocumentImage page, PlatformKeys keys) throws Exception {
        LumaBlocks blocks = LumaBlocks.of(page);
        new SealLayer(keys, new SecureRandom()).write(blocks, SealLayer.order(keys, blocks), DIPLOMA,
                NameZoneCheck.measure(page, NameZoneCheckTest.ZONE));
        return blocks.toImage();
    }

    static Optional<IssuedDiploma> read(DocumentImage page, PlatformKeys keys) throws Exception {
        LumaBlocks blocks = LumaBlocks.of(page);
        return new SealLayer(keys, new SecureRandom()).read(blocks, SealLayer.order(keys, blocks))
                .map(SealCodec.Content::diploma);
    }

    static DocumentImage jpeg(DocumentImage page, float quality) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        ImageWriteParam param = writer.getDefaultWriteParam();
        param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
        param.setCompressionQuality(quality);
        try (MemoryCacheImageOutputStream out = new MemoryCacheImageOutputStream(bytes)) {
            writer.setOutput(out);
            writer.write(null, new IIOImage(page.pixels(), null, null), param);
        } finally {
            writer.dispose();
        }
        return new DocumentImage(ImageIO.read(new ByteArrayInputStream(bytes.toByteArray())));
    }

    /** Shrunk then brought back to its size (task 6 does the re-alignment in real use). */
    static DocumentImage resized(DocumentImage page, double scale) {
        int small = (int) (SIDE * scale);
        return new DocumentImage(scale(scale(page.pixels(), small), SIDE));
    }

    private static BufferedImage scale(BufferedImage image, int side) {
        BufferedImage out = new BufferedImage(side, side, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.drawImage(image, 0, 0, side, side, null);
        g.dispose();
        return out;
    }

    @Test
    void theSealIsReadBack() throws Exception {
        assertEquals(Optional.of(DIPLOMA), read(seal(page(), keys(1)), keys(1)));
    }

    /** SR-DIM-04: invisible to the eye. */
    @Test
    void theSealIsInvisible() throws Exception {
        DocumentImage original = page();
        double db = Psnr.of(original, seal(original, keys(1)));
        assertTrue(db >= Psnr.MIN_INVISIBLE_DB, db + " dB");
    }

    /** The sealed page is saved as JPEG q95 in the PDF; a phone may compress it again. */
    @Test
    void survivesJpeg() throws Exception {
        assertEquals(Optional.of(DIPLOMA), read(jpeg(jpeg(seal(page(), keys(1)), 0.95f), 0.75f), keys(1)));
    }

    /** The hardest case of the prototype: 75 % resize, JPEG 75, back to size. */
    @Test
    void survivesResizingAndJpeg() throws Exception {
        DocumentImage attacked = resized(jpeg(jpeg(seal(page(), keys(1)), 0.95f), 0.75f), 0.75);
        assertEquals(Optional.of(DIPLOMA), read(attacked, keys(1)));
    }

    /** Another platform's keys (another order or another encryption key) read nothing. */
    @Test
    void anotherPlatformReadsNothing() throws Exception {
        DocumentImage sealed = seal(page(), keys(1));
        assertEquals(Optional.empty(), read(sealed, keys(50)));
    }

    @Test
    void aPageWithoutSealGivesNothing() throws Exception {
        assertEquals(Optional.empty(), read(page(), keys(1)));
    }

    @Test
    void aPageTooSmallIsRefused() throws Exception {
        DocumentImage small = new DocumentImage(new BufferedImage(800, 800, BufferedImage.TYPE_INT_RGB));
        assertThrows(IllegalArgumentException.class, () -> seal(small, keys(1)));
        assertEquals(Optional.empty(), read(small, keys(1)));
    }

    @Test
    void anInterruptedSealStops() {
        Thread.currentThread().interrupt();
        try {
            assertThrows(InterruptedException.class, () -> seal(page(), keys(1)));
        } finally {
            Thread.interrupted();                               // leave the thread clean
        }
    }
}