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

    /**
     * Every pixel that changes when the name changes lies inside nameLine(): short, long (shrunk),
     * accented names, centred or not. So the engine's name check covers whatever name is printed.
     */
    @Test
    void theNameLineHoldsEveryName() {
        String[] names = {"YAO Ali", "N'GUESSAN Kouadio Ange", "ÉLÉONORE Gbêhi Ŋgoran",
                "KOUASSI N'GUESSAN Ange-Emmanuel Marie-Joséphine Akissi Adjoua"};
        TemplateLayout standard = TemplateLayout.standard();
        java.util.Map<TemplateLayout.Field, TemplateLayout.Position> moved = new java.util.EnumMap<>(TemplateLayout.Field.class);
        moved.putAll(standard.fields());
        moved.put(TemplateLayout.Field.NAME, new TemplateLayout.Position(0.30, 0.55, true));
        for (TemplateLayout layout : new TemplateLayout[] {standard, new TemplateLayout(moved)}) {
            BufferedImage background = blank();
            DiplomaComposer.NameLine line = COMPOSER.nameLine(layout, background.getWidth(), background.getHeight());
            int left = (int) Math.floor(line.x() * background.getWidth());
            int top = (int) Math.floor(line.y() * background.getHeight());
            int right = (int) Math.ceil((line.x() + line.width()) * background.getWidth());
            int bottom = (int) Math.ceil((line.y() + line.height()) * background.getHeight());
            BufferedImage reference = COMPOSER.compose(background, layout, withName("YA Li"));
            for (String name : names) {
                BufferedImage page = COMPOSER.compose(background, layout, withName(name));
                int inside = 0;
                for (int y = 0; y < page.getHeight(); y++) {
                    for (int x = 0; x < page.getWidth(); x++) {
                        if (page.getRGB(x, y) != reference.getRGB(x, y)) {
                            assertTrue(x >= left && x < right && y >= top && y < bottom,
                                    name + ": pixel " + x + "," + y + " outside the name line");
                            inside++;
                        }
                    }
                }
                assertTrue(inside > 1000, name + " drew nothing");
            }
            assertTrue(line.height() < 0.08, "the line stays a line: " + line);
        }
    }

    private static DiplomaText withName(String name) {
        return new DiplomaText(name, TEXT.title(), TEXT.mention(), TEXT.issuedOn(), TEXT.holderId());
    }
}
