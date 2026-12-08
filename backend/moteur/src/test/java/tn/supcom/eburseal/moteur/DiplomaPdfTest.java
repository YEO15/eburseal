package tn.supcom.eburseal.moteur;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentInformation;
import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The sealed page as a PDF: rendered back to the same page, the seal still read, no metadata. */
class DiplomaPdfTest {

    /** Exactly the same size (a pixel less would shift the 8x8 blocks), test page and real A4. */
    @Test
    void renderedBackToTheSamePage() throws Exception {
        DocumentImage page = SealLayerTest.page();
        DocumentImage back = PdfRasterizer.firstPage(DiplomaPdf.of(page));
        assertEquals(page.pixels().getWidth(), back.pixels().getWidth(), "width");
        assertEquals(page.pixels().getHeight(), back.pixels().getHeight(), "height");
        double db = Psnr.of(page, back);
        assertTrue(db >= 38, db + " dB: only one JPEG at quality 95 between the two");

        DocumentImage a4 = new DocumentImage(new BufferedImage(2480, 3508, BufferedImage.TYPE_INT_RGB));
        DocumentImage a4Back = PdfRasterizer.firstPage(DiplomaPdf.of(a4));
        assertEquals(2480, a4Back.pixels().getWidth(), "A4 width");
        assertEquals(3508, a4Back.pixels().getHeight(), "A4 height");
    }

    /** End to end: seal, PDF, render back, extract: the signed diploma is read again. */
    @Test
    void theSealSurvivesThePdf() throws Exception {
        DctEngine engine = new DctEngine(SealLayerTest.keys(1), new SecureRandom());
        SealedDocument sealed = engine.seal(SealLayerTest.page(), DctEngineTest.DIPLOMA, DctEngineTest.COPY,
                DctEngineTest.SUPCOM, NameZoneCheckTest.ZONE);
        DocumentImage back = PdfRasterizer.firstPage(DiplomaPdf.of(sealed.image()));
        assertEquals(Optional.of(DctEngineTest.DIPLOMA), engine.extract(back, DctEngineTest.NO_KEYS).seal());
    }

    /** Nothing about the holder outside the pixels: no title, author, producer, creator or XMP. */
    @Test
    void carriesNoMetadata() throws Exception {
        byte[] pdf = DiplomaPdf.of(SealLayerTest.page());
        try (PDDocument document = Loader.loadPDF(pdf)) {
            assertEquals(1, document.getNumberOfPages());
            PDDocumentInformation info = document.getDocumentInformation();
            assertNull(info.getTitle());
            assertNull(info.getAuthor());
            assertNull(info.getProducer());
            assertNull(info.getCreator());
            assertNull(info.getSubject());
            assertNull(info.getKeywords());
            assertNull(document.getDocumentCatalog().getMetadata());
        }
    }

    /** The page is stored as a JPEG stream (not re-compressed losslessly), within the upload limit. */
    @Test
    void oneJpegWithinTheUploadLimit() throws Exception {
        byte[] pdf = DiplomaPdf.of(SealLayerTest.page());
        assertTrue(pdf.length < PdfRasterizer.MAX_BYTES, pdf.length + " bytes");
        assertTrue(new String(pdf, StandardCharsets.ISO_8859_1).contains("/DCTDecode"), "JPEG stream");
    }

    @Test
    void refusesAMissingPage() {
        assertThrows(NullPointerException.class, () -> DiplomaPdf.of(null));
    }
}