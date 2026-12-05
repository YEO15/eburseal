package tn.supcom.eburseal.template;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.time.LocalDate;
import java.util.Optional;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/** Task 21: a template filled in for one holder, with the fonts bundled in the application. */
class DiplomaComposerTest {

    private static final DiplomaComposer COMPOSER = new DiplomaComposer();
    private static final DiplomaText TEXT = new DiplomaText("N'GUESSAN Kouadio Ange", "Master Cybersécurité",
            Optional.of("Très bien"), LocalDate.of(2026, 12, 9), Optional.of("ETU-2026-0412"));

    @BeforeAll
    static void loadFonts() {
        COMPOSER.init();                         // also proves text can be drawn headless
    }

    private static BufferedImage blank() {
        BufferedImage page = new BufferedImage(2480, 1754, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < page.getHeight(); y++) {
            for (int x = 0; x < page.getWidth(); x++) {
                page.setRGB(x, y, 0xFBF8EF);
            }
        }
        return page;
    }

    private static int ink(BufferedImage page, Rectangle r) {
        int dark = 0;
        for (int y = r.y; y < r.y + r.height; y++) {
            for (int x = r.x; x < r.x + r.width; x++) {
                if ((page.getRGB(x, y) & 0xFF) < 128) {
                    dark++;
                }
            }
        }
        return dark;
    }

    @Test
    void nameIsWrittenWhereItWasPlaced() {
        BufferedImage page = COMPOSER.compose(blank(), TemplateLayout.standard(), TEXT);
        int y = (int) (0.42 * page.getHeight());
        assertTrue(ink(page, new Rectangle(700, y - 30, 1080, 60)) > 2000, "name around its position");
        assertEquals(0, ink(page, new Rectangle(0, 0, 2480, 300)), "nothing written elsewhere");
    }

    @Test
    void hiddenFieldsAreNotWritten() {
        TemplateLayout layout = TemplateLayout.parse(TemplateLayout.standard().toJson().toString()
                .replace("\"holder\":{\"x\":0.5,\"y\":0.63,\"shown\":true}", "\"holder\":{\"x\":0.5,\"y\":0.63,\"shown\":false}"))
                .orElseThrow();
        BufferedImage page = COMPOSER.compose(blank(), layout, TEXT);
        int y = (int) (0.63 * page.getHeight());
        assertEquals(0, ink(page, new Rectangle(900, y - 20, 680, 40)));
    }

    @Test
    void templateIsNeverModified() {
        BufferedImage template = blank();
        COMPOSER.compose(template, TemplateLayout.standard(), TEXT);
        assertEquals(0, ink(template, new Rectangle(0, 0, 2480, 1754)));
    }

    @Test
    void longNamesAreMadeSmallerNotCut() {
        DiplomaText longName = new DiplomaText("KOUASSI N'GUESSAN Ange-Emmanuel Marie-Joséphine Akissi Adjoua Épse BAMBA",
                "Licence", Optional.empty(), LocalDate.of(2026, 12, 9), Optional.empty());
        BufferedImage page = COMPOSER.compose(blank(), TemplateLayout.standard(), longName);
        assertEquals(0, ink(page, new Rectangle(0, 0, 180, 1754)), "stays inside the page margins");
    }

    @Test
    void charactersTheFontCannotDrawAreRefused() {
        DiplomaText chinese = new DiplomaText("王小明 Li", "Licence", Optional.empty(), LocalDate.of(2026, 12, 9), Optional.empty());
        assertThrows(IllegalArgumentException.class, () -> COMPOSER.compose(blank(), TemplateLayout.standard(), chinese));
    }

    @Test
    void datesAreWrittenTheFrenchWay() {
        assertEquals("1er décembre 2026", DiplomaComposer.date(LocalDate.of(2026, 12, 1)));
        assertEquals("9 décembre 2026", DiplomaComposer.date(LocalDate.of(2026, 12, 9)));
    }

    @Test
    void previewIsSmall() {
        BufferedImage page = COMPOSER.compose(blank(), TemplateLayout.standard(), TEXT);
        byte[] jpeg = DiplomaComposer.preview(page);
        assertTrue(jpeg.length < 300_000, "small enough for a screen: " + jpeg.length);
        assertEquals(DiplomaComposer.PREVIEW_WIDTH, DiplomaComposer.reduced(page).getWidth());
    }
}
