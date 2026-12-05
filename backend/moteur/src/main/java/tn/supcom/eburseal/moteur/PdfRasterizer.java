package tn.supcom.eburseal.moteur;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.io.MemoryUsageSetting;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.Objects;

/**
 * Turns a one-page PDF diploma into a picture (SR-INT-02): only the pixels are kept, never the
 * PDF itself, so JavaScript, forms, attachments and links of the uploaded file are dropped.
 *
 * <p>Parsing a PDF is the riskiest step of the engine (a hostile file targets the parser), so it
 * refuses early and cheaply, BEFORE rendering anything:
 * <ul>
 *   <li>more than {@value #MAX_BYTES} bytes;</li>
 *   <li>encrypted documents (their content cannot be inspected);</li>
 *   <li>anything but exactly one page (a diploma is one page);</li>
 *   <li>a page that would exceed the bounds of {@link DocumentImage} at {@value #DPI} dpi
 *       (a tiny file can declare a gigantic page and exhaust memory).</li>
 * </ul>
 * The parser itself may use at most {@value #PARSE_MEMORY} bytes of memory. These limits are the
 * same as the upload validation (task 12, UploadLimits): a file accepted there is always
 * processable here. The time limit (30 s, bounded concurrency) is enforced by the bounded
 * executor of task 27; this class checks {@link Thread#interrupted()} so that it can be stopped.
 */
public final class PdfRasterizer {

    /** Resolution of the picture (SR-INT-02): an A4 page gives about 2480 x 3508 pixels. */
    public static final int DPI = 300;
    /** Largest accepted PDF: 10 MiB, as UploadLimits.MAX_BYTES (task 12). */
    public static final int MAX_BYTES = 10 * 1024 * 1024;
    /** Memory PDFBox may use to parse one PDF: 64 MiB, as UploadLimits.PDF_PARSE_MEMORY (task 12). */
    public static final long PARSE_MEMORY = 64L * 1024 * 1024;

    private static final float POINTS_PER_INCH = 72f;

    private PdfRasterizer() {
    }

    /**
     * @return the page as a picture, within the bounds of {@link DocumentImage}
     * @throws IOException              the bytes are not a readable PDF
     * @throws IllegalArgumentException the PDF is readable but refused (size, encryption, pages, page size)
     * @throws InterruptedException     the time limit was reached (task 27)
     */
    public static DocumentImage firstPage(byte[] pdf) throws IOException, InterruptedException {
        Objects.requireNonNull(pdf, "pdf");
        if (pdf.length > MAX_BYTES) {
            throw new IllegalArgumentException("PDF too large");
        }
        try (PDDocument document = Loader.loadPDF(pdf, "", null, null,
                MemoryUsageSetting.setupMainMemoryOnly(PARSE_MEMORY).streamCache)) {
            if (document.isEncrypted()) {
                throw new IllegalArgumentException("encrypted PDF refused");
            }
            if (document.getNumberOfPages() != 1) {
                throw new IllegalArgumentException("a diploma has exactly one page");
            }
            checkPageSize(document.getPage(0).getCropBox());
            if (Thread.interrupted()) {
                throw new InterruptedException();
            }
            BufferedImage picture = new PDFRenderer(document).renderImageWithDPI(0, DPI, ImageType.RGB);
            return new DocumentImage(picture);       // bounds checked again by DocumentImage
        }
    }

    /** Refuses a page whose picture would be too large, before any memory is allocated for it. */
    private static void checkPageSize(PDRectangle box) {
        double width = Math.ceil(box.getWidth() / POINTS_PER_INCH * DPI);
        double height = Math.ceil(box.getHeight() / POINTS_PER_INCH * DPI);
        if (width < DocumentImage.MIN_SIDE || height < DocumentImage.MIN_SIDE
                || width > DocumentImage.MAX_SIDE || height > DocumentImage.MAX_SIDE
                || width * height > DocumentImage.MAX_PIXELS) {
            throw new IllegalArgumentException("page size out of bounds");
        }
    }
}