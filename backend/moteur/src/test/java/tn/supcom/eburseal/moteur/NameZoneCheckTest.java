package tn.supcom.eburseal.moteur;

import org.junit.jupiter.api.Test;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A name replaced on a real page is seen; the usual damage of a photo or a scan is not mistaken for it. */
class NameZoneCheckTest {

    /** On {@link SealLayerTest#page()}, the second line plays the holder's name (baseline 550, 60 px). */
    static final NameZone ZONE = new NameZone(0.05, 485 / 1800.0, 0.90, 90 / 1800.0);

    /** The page with another text on the "name" line, printed the same way: what a forger would do. */
    static DocumentImage renamed(DocumentImage page, String name) {
        BufferedImage source = page.pixels();
        BufferedImage out = new BufferedImage(source.getWidth(), source.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.drawImage(source, 0, 0, null);
        for (int y = 485; y < 575; y++) {                       // the security background, redrawn
            for (int x = 0; x < source.getWidth(); x++) {
                int v = (int) (232 + 6 * Math.sin(x / 9.0 + Math.sin(y / 40.0) * 3) + 5 * Math.sin(y / 11.0 + x / 57.0));
                out.setRGB(x, y, new Color(v, v - 2, v - 6).getRGB());
            }
        }
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(new Color(25, 25, 35));
        g.setFont(TestFonts.serif(Font.PLAIN, 60));
        g.drawString(name, 150, 550);
        g.dispose();
        return new DocumentImage(out);
    }

    @Test
    void theSamePageMatchesAfterUsualDamage() {
        DocumentImage page = SealLayerTest.page();
        byte[] check = NameZoneCheck.measure(page, ZONE);
        assertEquals(MarkReading.PRESENT, NameZoneCheck.compare(page, check));
        assertEquals(MarkReading.PRESENT, NameZoneCheck.compare(SealBenchTest.jpeg(SealBenchTest.jpeg(page, 0.95f), 0.75f), check));
        assertEquals(MarkReading.PRESENT, NameZoneCheck.compare(SealBenchTest.resized(SealBenchTest.jpeg(page, 0.75f), 0.75), check));
        assertEquals(MarkReading.PRESENT, NameZoneCheck.compare(SealBenchTest.jpeg(page, 0.50f), check));
    }

    @Test
    void anotherNameDoesNotMatch() {
        DocumentImage page = SealLayerTest.page();
        byte[] check = NameZoneCheck.measure(page, ZONE);
        for (String name : new String[] {"DIPLOME D'ARCHITECTE", "MASTER EN DROIT", "DIPLOME D'INGENIEUR EN CHEF", "DIPLOME"}) {
            assertEquals(MarkReading.ABSENT, NameZoneCheck.compare(SealBenchTest.jpeg(renamed(page, name), 0.75f), check), name);
        }
    }

    /**
     * An honest holder's name with a coffee stain, a pen stroke or a round stamp across it: the
     * check may hesitate (UNREADABLE, verdict UNDETERMINED) but never says ABSENT (FORGED).
     */
    @Test
    void aStainOrAStrokeOnAnHonestNameIsNeverForged() {
        DocumentImage page = SealLayerTest.page();
        byte[] check = NameZoneCheck.measure(page, ZONE);
        for (String mark : new String[] {"stain", "stroke", "stamp", "underline"}) {
            BufferedImage marked = new BufferedImage(page.pixels().getWidth(), page.pixels().getHeight(), BufferedImage.TYPE_INT_RGB);
            Graphics2D g = marked.createGraphics();
            g.drawImage(page.pixels(), 0, 0, null);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            switch (mark) {
                case "stain" -> {                       // coffee: a pale brown blot over a third of the name
                    g.setColor(new Color(150, 110, 60, 70));
                    g.fillOval(420, 470, 320, 130);
                }
                case "stroke" -> {                      // a blue ballpoint stroke across the line
                    g.setColor(new Color(30, 50, 160));
                    g.setStroke(new java.awt.BasicStroke(3f));
                    g.drawLine(200, 560, 1100, 500);
                }
                case "stamp" -> {                       // a round red stamp half over the name
                    g.setColor(new Color(190, 30, 40, 120));
                    g.setStroke(new java.awt.BasicStroke(6f));
                    g.drawOval(900, 440, 180, 180);
                }
                default -> {                            // a ruler line under the name
                    g.setColor(new Color(40, 40, 40));
                    g.setStroke(new java.awt.BasicStroke(2f));
                    g.drawLine(150, 566, 1000, 566);
                }
            }
            g.dispose();
            MarkReading read = NameZoneCheck.compare(SealBenchTest.jpeg(new DocumentImage(marked), 0.85f), check);
            assertNotEquals(MarkReading.ABSENT, read, mark);
        }
    }

    /** The three answers by difference: up to 2 PRESENT, from 3.5 ABSENT, in between UNREADABLE. */
    @Test
    void aGreyZoneSeparatesPresentFromForged() {
        assertTrue(NameZoneCheck.MAX_STRIP_DIFFERENCE < NameZoneCheck.MIN_FORGED_DIFFERENCE);
        assertTrue(NameZoneCheck.MIN_FORGED_DIFFERENCE <= 4.0, "measured: another name is at 4.0 or more");
    }

    /**
     * The check does not depend on the font or the machine: the platform's font and the system's
     * logical serif (DejaVu on Linux, Times New Roman on Windows), 24 to 60 pixels, black or pale
     * grey ink, the page itself and after JPEG 75 all match. A real name is far beyond these cases
     * (bold, about 77 pixels at 300 dpi, near-black ink).
     */
    @Test
    void theCheckDoesNotDependOnTheFont() {
        for (Font font : new Font[] {TestFonts.serif(Font.PLAIN, 24), TestFonts.serif(Font.PLAIN, 36),
                TestFonts.serif(Font.PLAIN, 60), new Font(Font.SERIF, Font.PLAIN, 24),
                new Font(Font.SERIF, Font.PLAIN, 36), new Font(Font.SERIF, Font.PLAIN, 60)}) {
            for (Color ink : new Color[] {new Color(25, 25, 35), new Color(110, 110, 120)}) {
                BufferedImage image = new BufferedImage(1800, 1800, BufferedImage.TYPE_INT_RGB);
                Graphics2D g = image.createGraphics();
                g.drawImage(renamed(SealLayerTest.page(), "").pixels(), 0, 0, null);   // the line wiped
                g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                g.setColor(ink);
                g.setFont(font);
                g.drawString("DIPLOME D'INGENIEUR", 150, 550);
                g.dispose();
                DocumentImage page = new DocumentImage(image);
                byte[] check = NameZoneCheck.measure(page, ZONE);
                String label = font.getFontName() + " " + font.getSize() + " px, ink " + ink.getRed();
                assertEquals(MarkReading.PRESENT, NameZoneCheck.compare(page, check), label);
                assertEquals(MarkReading.PRESENT, NameZoneCheck.compare(SealBenchTest.jpeg(page, 0.75f), check), label);
            }
        }
    }

    /** A page shifted by a few pixels (a re-aligned photo is never exact) still matches. */
    @Test
    void aSmallShiftIsTolerated() {
        DocumentImage page = SealLayerTest.page();
        byte[] check = NameZoneCheck.measure(page, ZONE);
        BufferedImage shifted = new BufferedImage(page.pixels().getWidth(), page.pixels().getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = shifted.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, shifted.getWidth(), shifted.getHeight());
        g.drawImage(page.pixels(), 5, -4, null);
        g.dispose();
        assertEquals(MarkReading.PRESENT, NameZoneCheck.compare(new DocumentImage(shifted), check));
    }

    /** No ink in the zone, or bytes that are not a check: nothing to judge, never PRESENT. */
    @Test
    void nothingToJudgeIsUnreadable() {
        DocumentImage page = SealLayerTest.page();
        NameZone empty = new NameZone(0.05, 0.93, 0.90, 0.04);          // bottom margin: paper only
        assertEquals(MarkReading.UNREADABLE, NameZoneCheck.compare(page, NameZoneCheck.measure(page, empty)));
        assertEquals(MarkReading.UNREADABLE, NameZoneCheck.compare(page, new byte[3]));
        assertEquals(MarkReading.UNREADABLE, NameZoneCheck.compare(page, null));
        byte[] noZone = NameZoneCheck.measure(page, ZONE);
        noZone[2] = noZone[0];                                          // right edge = left edge
        assertEquals(MarkReading.UNREADABLE, NameZoneCheck.compare(page, noZone));
    }

    /** The zone is kept on 4 bytes, rounded outward: it can only grow, never cut the name. */
    @Test
    void theZoneIsStoredRoundedOutward() {
        NameZone back = NameZone.fromBytes(ZONE.toBytes(), 0);
        assertTrue(back.x() <= ZONE.x() && back.y() <= ZONE.y());
        assertTrue(back.x() + back.width() >= ZONE.x() + ZONE.width() - 1e-9);
        assertTrue(back.y() + back.height() >= ZONE.y() + ZONE.height() - 1e-9);
        assertThrows(IllegalArgumentException.class, () -> new NameZone(0.5, 0.5, 0.6, 0.1));
        assertThrows(IllegalArgumentException.class, () -> new NameZone(-0.1, 0.5, 0.2, 0.1));
        assertThrows(IllegalArgumentException.class, () -> new NameZone(0.1, 0.5, 0, 0.1));
    }

    /** The name cannot be read back from the stored bytes: only 48 coarse ink levels. */
    @Test
    void theCheckIsSmallAndCoarse() {
        byte[] check = NameZoneCheck.measure(SealLayerTest.page(), ZONE);
        assertEquals(NameZoneCheck.BYTES, check.length);
        assertEquals(28, check.length);
        int[] profile = NameZoneCheck.profile(SealLayerTest.page(), ZONE);
        assertEquals(15, Arrays.stream(profile).max().orElseThrow());     // scaled to the darkest strip
        assertArrayEquals(Arrays.copyOf(check, 4), ZONE.toBytes());
    }
}
