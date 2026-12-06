package tn.supcom.eburseal.moteur;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Objects;

/**
 * Task 9 (contract v5): the sealed page handed to the issuer, as a one-page PDF holding a single
 * JPEG image at quality {@value #QUALITY} (an A4 page at 300 dpi weighs about 2.5 to 3 MB).
 *
 * <ul>
 *   <li>The image is embedded as it is (DCT stream): PDFBox does not compress it a second time,
 *       so the marks lose only what one JPEG at quality 95 removes (the seal is measured to
 *       survive JPEG 95 then JPEG 75, task 8).</li>
 *   <li>{@link PdfRasterizer} renders it back at {@value PdfRasterizer#DPI} dpi to exactly the
 *       same size: the 8x8 blocks, and so the seal, stay where they were.</li>
 *   <li>No metadata: no title, author, producer or XMP. The holder's name is only in the pixels.</li>
 * </ul>
 */
public final class DiplomaPdf {

    /** JPEG quality of the page in the PDF (contract v5). */
    public static final float QUALITY = 0.95f;
    private static final float POINTS_PER_INCH = 72f;

    private DiplomaPdf() {
    }

    public static byte[] of(DocumentImage page) throws IOException {
        Objects.requireNonNull(page, "page");
        BufferedImage picture = page.pixels();
        byte[] jpeg = jpeg(picture);
        try (PDDocument document = new PDDocument()) {
            float pointsPerPixel = POINTS_PER_INCH / PdfRasterizer.DPI;
            float imageWidth = picture.getWidth() * pointsPerPixel;
            float imageHeight = picture.getHeight() * pointsPerPixel;
            // PDFBox renders floor(points x 300 / 72) pixels: with the exact size, rounding gives one
            // pixel less (2480 px -> 2479), a column of 8x8 blocks is lost and the seal can no longer
            // be read. Half a pixel more on the right and at the bottom makes floor() land on the
            // exact size; the image is drawn at the top left, so its pixels stay where they were.
            float pageWidth = (picture.getWidth() + 0.5f) * pointsPerPixel;
            float pageHeight = (picture.getHeight() + 0.5f) * pointsPerPixel;
            PDPage pdfPage = new PDPage(new PDRectangle(pageWidth, pageHeight));
            document.addPage(pdfPage);
            PDImageXObject image = JPEGFactory.createFromByteArray(document, jpeg);
            try (PDPageContentStream content = new PDPageContentStream(document, pdfPage)) {
                content.drawImage(image, 0, pageHeight - imageHeight, imageWidth, imageHeight);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream(jpeg.length + 4096);
            document.save(out);
            return out.toByteArray();
        }
    }

    /** Baseline JPEG, quality {@value #QUALITY}, RGB (an alpha channel would be dropped first). */
    static byte[] jpeg(BufferedImage picture) throws IOException {
        BufferedImage rgb = picture;
        if (picture.getType() != BufferedImage.TYPE_INT_RGB && picture.getType() != BufferedImage.TYPE_3BYTE_BGR) {
            rgb = new BufferedImage(picture.getWidth(), picture.getHeight(), BufferedImage.TYPE_INT_RGB);
            Graphics2D g = rgb.createGraphics();
            try {
                g.drawImage(picture, 0, 0, null);
            } finally {
                g.dispose();
            }
        }
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (MemoryCacheImageOutputStream out = new MemoryCacheImageOutputStream(bytes)) {
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(QUALITY);
            writer.setOutput(out);
            writer.write(null, new IIOImage(rgb, null, null), param);
        } finally {
            writer.dispose();
        }
        return bytes.toByteArray();
    }
}