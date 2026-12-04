package tn.supcom.eburseal.moteur;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.awt.image.BufferedImage;
import org.junit.jupiter.api.Test;

class DocumentImageTest {

    private static BufferedImage image(int w, int h) {
        return new BufferedImage(w, h, BufferedImage.TYPE_BYTE_GRAY);
    }

    @Test
    void acceptsAnA4PageAt300Dpi() {
        assertDoesNotThrow(() -> new DocumentImage(image(2480, 3508)));
    }

    @Test
    void refusesTooSmallImages() {
        assertThrows(IllegalArgumentException.class, () -> new DocumentImage(image(255, 1000)));
    }

    @Test
    void refusesTooLongSides() {
        assertThrows(IllegalArgumentException.class, () -> new DocumentImage(image(10_001, 300)));
    }

    @Test
    void refusesTooManyPixelsEvenWithValidSides() {
        // 7000 x 7000 = 49 MP > 40 MP, each side under 10 000
        assertThrows(IllegalArgumentException.class, () -> new DocumentImage(image(7000, 7000)));
    }

    @Test
    void refusesNull() {
        assertThrows(NullPointerException.class, () -> new DocumentImage(null));
    }

    @Test
    void unreadableExtractionCarriesNothing() {
        Extraction e = Extraction.unreadable();
        assertFalse(e.aligned());
        assertFalse(e.seal().isPresent());
        assertFalse(e.copyId().isPresent());
    }
}
