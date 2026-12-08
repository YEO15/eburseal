package tn.supcom.eburseal.moteur;

import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;
import java.security.SecureRandom;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Task 6, first version: a resized page is read again; a cut page stays UNDETERMINED. */
class RealignmentTest {

    /** The test pages are 1800 x 1800: the engine brings pictures back to that size. */
    private final DctEngine engine = new DctEngine(SealLayerTest.keys(1), new SecureRandom(), SealLayerTest.SIDE);

    private DocumentImage sealed() throws Exception {
        return engine.seal(SealLayerTest.page(), DctEngineTest.DIPLOMA, DctEngineTest.COPY, DctEngineTest.SUPCOM,
                NameZoneCheckTest.ZONE).image();
    }

    private static DocumentImage scaled(DocumentImage page, double scale) {
        int side = (int) Math.round(page.pixels().getWidth() * scale);
        return new DocumentImage(Realignment.resize(page.pixels(), side, side));
    }

    @Test
    void candidatesKeepTheProportionsAndTryOneBlockAround() {
        List<DocumentImage> candidates = Realignment.candidates(
                new DocumentImage(new BufferedImage(1200, 900, BufferedImage.TYPE_INT_RGB)), 1800);
        assertEquals(3, candidates.size());
        assertEquals(1800, candidates.get(0).pixels().getWidth());
        assertEquals(1350, candidates.get(0).pixels().getHeight());
        assertEquals(1342, candidates.get(1).pixels().getHeight());
        assertEquals(1358, candidates.get(2).pixels().getHeight());
        List<DocumentImage> portrait = Realignment.candidates(
                new DocumentImage(new BufferedImage(900, 1200, BufferedImage.TYPE_INT_RGB)), 1800);
        assertEquals(1350, portrait.get(0).pixels().getWidth());
        assertEquals(1800, portrait.get(0).pixels().getHeight());
    }

    /** Already at the size of issued pages: read as it is, nothing more to try. */
    @Test
    void aPageAtTheRightSizeHasNoCandidate() {
        assertTrue(Realignment.candidates(SealLayerTest.page(), 1800).isEmpty());
    }

    /** A screenshot or an image saved smaller: the seal and the marks are read again. */
    @Test
    void aResizedPageIsReadAgain() throws Exception {
        DocumentImage page = sealed();
        for (double scale : new double[] {0.75, 0.6, 1.25}) {
            Extraction read = engine.extract(scaled(page, scale), DctEngineTest.SUPCOM_KEYS);
            assertTrue(read.aligned(), "scale " + scale);
            assertEquals(Optional.of(DctEngineTest.DIPLOMA), read.seal(), "scale " + scale);
            assertEquals(MarkReading.PRESENT, read.watermark(), "scale " + scale);
            assertEquals(Optional.of(DctEngineTest.COPY), read.copyId(), "scale " + scale);
        }
    }

    /** A resized page, then saved as JPEG 75 (a photo sent by a messaging app). */
    @Test
    void aResizedThenCompressedPageIsReadAgain() throws Exception {
        Extraction read = engine.extract(SealBenchTest.jpeg(scaled(sealed(), 0.75), 0.75f), DctEngineTest.SUPCOM_KEYS);
        assertEquals(Optional.of(DctEngineTest.DIPLOMA), read.seal());
        assertEquals(MarkReading.PRESENT, read.watermark());
    }

    /** Limit of this version: a page cut by a few pixels is not re-aligned: UNDETERMINED, never AUTHENTIC. */
    @Test
    void aCutPageStaysUnreadable() throws Exception {
        BufferedImage page = sealed().pixels();
        DocumentImage cut = new DocumentImage(page.getSubimage(12, 0, page.getWidth() - 12, page.getHeight()));
        assertFalse(engine.extract(cut, DctEngineTest.SUPCOM_KEYS).aligned());
    }
}
