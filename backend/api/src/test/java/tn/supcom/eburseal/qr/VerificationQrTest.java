package tn.supcom.eburseal.qr;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import java.awt.Image;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.Map;
import java.util.UUID;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import org.junit.jupiter.api.Test;

/** Task 21: the QR code printed on a diploma, read back as a phone would. */
class VerificationQrTest {

    private static final UUID ID = UUID.fromString("3f2b8c1e-9a4d-4c7b-8e2f-1a2b3c4d5e6f");
    private static final String LINK = "https://www.eburseal.me/d/" + ID;

    /** An A4 page at 300 dpi: white, with a block of "text" in the middle. */
    private static BufferedImage page() {
        BufferedImage page = new BufferedImage(2480, 3508, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < page.getHeight(); y++) {
            for (int x = 0; x < page.getWidth(); x++) {
                boolean text = y > 1200 && y < 2200 && x > 300 && x < 2180 && (y / 12) % 3 == 0 && (x / 9) % 4 != 0;
                page.setRGB(x, y, text ? 0x202020 : 0xFFFFFF);
            }
        }
        return page;
    }

    private static String read(BufferedImage image) throws Exception {
        int[] pixels = image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
        BinaryBitmap bitmap = new BinaryBitmap(new HybridBinarizer(
                new RGBLuminanceSource(image.getWidth(), image.getHeight(), pixels)));
        return new QRCodeReader().decode(bitmap, Map.of(DecodeHintType.TRY_HARDER, true)).getText();
    }

    @Test
    void phoneReadsTheLinkOfTheDiploma() throws Exception {
        VerificationQr.Stamped stamped = VerificationQr.stamp(page(), LINK);
        assertEquals(LINK, read(stamped.image()));
    }

    @Test
    void linkCarriesNoPersonalData() {
        assertEquals(LINK, VerificationQr.link("https://www.eburseal.me", ID));
    }

    /** Printed, photographed, re-compressed: the code survives JPEG 75 and a 75 % resize. */
    @Test
    void survivesJpegAndResizing() throws Exception {
        BufferedImage stamped = VerificationQr.stamp(page(), LINK).image();
        Image small = stamped.getScaledInstance(stamped.getWidth() * 3 / 4, stamped.getHeight() * 3 / 4, Image.SCALE_SMOOTH);
        BufferedImage resized = new BufferedImage(stamped.getWidth() * 3 / 4, stamped.getHeight() * 3 / 4, BufferedImage.TYPE_INT_RGB);
        resized.getGraphics().drawImage(small, 0, 0, null);
        assertEquals(LINK, read(jpeg(resized, 0.75f)));
    }

    @Test
    void originalPageIsNeverModified() {
        BufferedImage page = page();
        int before = page.getRGB(2400, 3400);
        VerificationQr.stamp(page, LINK);
        assertEquals(before, page.getRGB(2400, 3400));
    }

    @Test
    void neverCoversTheStampOfTheInstitution() {
        BufferedImage page = page();
        for (int y = 2900; y < 3500; y++) {                 // the institution's stamp, bottom right
            for (int x = 1900; x < 2480; x++) {
                page.setRGB(x, y, 0x1030A0);
            }
        }
        Rectangle area = VerificationQr.stamp(page, LINK).area();
        assertTrue(!area.intersects(new Rectangle(1900, 2900, 580, 608)), "the stamp is covered: " + area);
        assertTrue(area.y > 1754, "still at the bottom of the page: " + area);
    }

    @Test
    void neverOnTheFrameOfTheDiploma() {
        BufferedImage page = page();
        for (int y = 0; y < page.getHeight(); y++) {        // a frame 8 px wide, 80 px from the edges
            for (int x = 0; x < page.getWidth(); x++) {
                boolean frame = (x >= 80 && x < 88) || (y >= 80 && y < 88)
                        || (x >= page.getWidth() - 88 && x < page.getWidth() - 80)
                        || (y >= page.getHeight() - 88 && y < page.getHeight() - 80);
                if (frame) {
                    page.setRGB(x, y, 0x14325C);
                }
            }
        }
        Rectangle area = VerificationQr.stamp(page, LINK).area();
        assertTrue(area.x + area.width < page.getWidth() - 88 && area.y + area.height < page.getHeight() - 88,
                "inside the frame expected, got " + area);
        assertEquals(LINK, assertDoesNotThrow(() -> read(VerificationQr.stamp(page, LINK).image())));
    }

    @Test
    void sizeFollowsThePage() {
        Rectangle area = VerificationQr.stamp(page(), LINK).area();
        assertTrue(area.width >= 200 && area.width <= 260, "about 2 cm at 300 dpi, got " + area.width);
        assertEquals(area.width, area.height);
    }

    @Test
    void pageTooSmallIsRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> VerificationQr.stamp(new BufferedImage(120, 120, BufferedImage.TYPE_INT_RGB), LINK));
    }

    @Test
    void siteMustBeAnHttpsOriginOnly() {
        assertEquals(VerificationQr.DEFAULT_SITE, VerificationQr.site(k -> null));
        assertEquals("https://www.test.local:8443", VerificationQr.site(k -> "https://www.test.local:8443"));
        for (String bad : new String[] {"http://www.eburseal.me", "https://www.eburseal.me/", "https://evil.tld/x",
                "javascript:alert(1)", "https://www.eburseal.me@evil.tld"}) {
            assertThrows(IllegalStateException.class, () -> VerificationQr.site(k -> bad), bad);
        }
    }

    private static BufferedImage jpeg(BufferedImage image, float quality) throws Exception {
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (var stream = ImageIO.createImageOutputStream(out)) {
            writer.setOutput(stream);
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(quality);
            writer.write(null, new IIOImage(image, null, null), param);
        } finally {
            writer.dispose();
        }
        return ImageIO.read(new ByteArrayInputStream(out.toByteArray()));
    }
}
