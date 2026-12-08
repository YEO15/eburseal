package tn.supcom.eburseal.moteur;

import java.awt.Font;
import java.awt.FontFormatException;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;

/**
 * The fonts of the platform (EburSeal Serif, the diploma font, OFL licence), loaded from the test
 * resources: tests draw the same glyphs on every machine. Font.SERIF is a logical font: DejaVu
 * Serif on Linux, Times New Roman on Windows, with different widths and stroke weights, so a
 * measurement on drawn text could pass on one system and fail on another.
 */
final class TestFonts {

    private static final Font REGULAR = load("EburSealSerif-Regular.ttf");
    private static final Font BOLD = load("EburSealSerif-Bold.ttf");
    private static final Font ITALIC = load("EburSealSerif-Italic.ttf");

    private TestFonts() {
    }

    /** {@code style}: Font.PLAIN, Font.BOLD or Font.ITALIC; size in pixels. */
    static Font serif(int style, float size) {
        Font base = style == Font.BOLD ? BOLD : style == Font.ITALIC ? ITALIC : REGULAR;
        return base.deriveFont(size);
    }

    private static Font load(String name) {
        try (InputStream in = TestFonts.class.getResourceAsStream("/fonts/" + name)) {
            if (in == null) {
                throw new IllegalStateException("missing test font " + name);
            }
            return Font.createFont(Font.TRUETYPE_FONT, in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (FontFormatException e) {
            throw new IllegalStateException(e);
        }
    }
}
