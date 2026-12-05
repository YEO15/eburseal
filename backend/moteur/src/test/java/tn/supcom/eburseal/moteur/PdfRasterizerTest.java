package tn.supcom.eburseal.moteur;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PdfRasterizerTest {

    /** A PDF of {@code pages} pages of size {@code size}, with a black square at the bottom left. */
    private static byte[] pdf(int pages, PDRectangle size) throws IOException {
        try (PDDocument document = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (int i = 0; i < pages; i++) {
                PDPage page = new PDPage(size);
                document.addPage(page);
                try (PDPageContentStream content = new PDPageContentStream(document, page)) {
                    content.setNonStrokingColor(0f, 0f, 0f);
                    content.addRect(0, 0, 72, 72);          // 1 inch = 300 pixels at 300 dpi
                    content.fill();
                }
            }
            document.save(out);
            return out.toByteArray();
        }
    }

    /** Task 1: an A4 diploma becomes a 300 dpi picture (about 2480 x 3508 pixels). */
    @Test
    void rendersAnA4PageAt300Dpi() throws Exception {
        DocumentImage picture = PdfRasterizer.firstPage(pdf(1, PDRectangle.A4));
        assertEquals(2480, picture.pixels().getWidth(), 1);
        assertEquals(3508, picture.pixels().getHeight(), 1);
    }

    /** The content is really drawn: black square at the bottom left, white paper elsewhere. */
    @Test
    void keepsTheContentOfThePage() throws Exception {
        DocumentImage picture = PdfRasterizer.firstPage(pdf(1, PDRectangle.A4));
        int height = picture.pixels().getHeight();
        assertTrue(LumaBlocks.luminance(picture.pixels().getRGB(150, height - 150)) < 20, "inside the square");
        assertTrue(LumaBlocks.luminance(picture.pixels().getRGB(1000, 1000)) > 235, "blank paper");
    }

    @Test
    void refusesMoreThanOnePage() throws Exception {
        byte[] twoPages = pdf(2, PDRectangle.A4);
        assertThrows(IllegalArgumentException.class, () -> PdfRasterizer.firstPage(twoPages));
    }

    /** A tiny file may declare a gigantic page: refused before rendering, not after an OutOfMemoryError. */
    @Test
    void refusesAGiganticPageBeforeRendering() throws Exception {
        byte[] huge = pdf(1, new PDRectangle(14_400, 14_400));   // 200 x 200 inches = 60000 px a side
        assertThrows(IllegalArgumentException.class, () -> PdfRasterizer.firstPage(huge));
    }

    @Test
    void refusesATinyPage() throws Exception {
        byte[] tiny = pdf(1, new PDRectangle(36, 36));             // half an inch = 150 px a side
        assertThrows(IllegalArgumentException.class, () -> PdfRasterizer.firstPage(tiny));
    }

    @Test
    void refusesWhatIsNotAPdf() {
        byte[] notPdf = "<html><script>alert(1)</script></html>".getBytes(StandardCharsets.UTF_8);
        assertThrows(IOException.class, () -> PdfRasterizer.firstPage(notPdf));
    }

    @Test
    void refusesAnOversizedFileWithoutParsingIt() {
        byte[] tooLarge = new byte[PdfRasterizer.MAX_BYTES + 1];
        assertThrows(IllegalArgumentException.class, () -> PdfRasterizer.firstPage(tooLarge));
    }

    @Test
    void stopsWhenInterrupted() throws Exception {
        byte[] a4 = pdf(1, PDRectangle.A4);
        Thread.currentThread().interrupt();
        assertThrows(InterruptedException.class, () -> PdfRasterizer.firstPage(a4));
        assertTrue(!Thread.currentThread().isInterrupted(), "interrupted flag consumed");
    }
}