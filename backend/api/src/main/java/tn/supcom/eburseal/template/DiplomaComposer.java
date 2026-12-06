package tn.supcom.eburseal.template;

import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontFormatException;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.font.FontRenderContext;
import java.awt.font.TextLayout;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.logging.Logger;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import tn.supcom.eburseal.template.TemplateLayout.Field;
import tn.supcom.eburseal.template.TemplateLayout.Position;

/**
 * Task 21: fills in an institution's template for one holder. Called by the issuance route
 * (task 9), then the QR code is stamped and the page sealed.
 *
 * <p>The look is decided here, not by the institution: one classic serif (EburSeal Serif, bundled,
 * OFL), sizes proportional to the page, near-black ink, every line centred on its position. A
 * line too long for the page is made smaller, down to {@value #MIN_SCALE} of its size; beyond,
 * the diploma is refused rather than cut.
 *
 * <p>Pure computation, headless: fonts come from the application, never from the system.
 */
@ApplicationScoped
public class DiplomaComposer {

    private static final Logger LOG = Logger.getLogger(DiplomaComposer.class.getName());
    private static final Color INK = new Color(0x1E, 0x1E, 0x28);
    private static final double MIN_SCALE = 0.55;
    /** Preview for the screens: small, never the full-resolution page. */
    static final int PREVIEW_WIDTH = 1000;
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.FRENCH);

    /** Size of each line as a share of the page height, and its style. */
    private enum Style {
        NAME(0.031, Font.BOLD), TITLE(0.024, Font.PLAIN), MENTION(0.018, Font.ITALIC),
        DATE(0.0165, Font.PLAIN), HOLDER(0.0145, Font.PLAIN);

        final double share;
        final int face;

        Style(double share, int face) {
            this.share = share;
            this.face = face;
        }
    }

    private Font regular;
    private Font bold;
    private Font italic;

    @PostConstruct
    void init() {
        regular = load("EburSealSerif-Regular.ttf");
        bold = load("EburSealSerif-Bold.ttf");
        italic = load("EburSealSerif-Italic.ttf");
        // Fail early: a server that cannot draw text must refuse to issue, not issue blank diplomas.
        BufferedImage probe = new BufferedImage(400, 100, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = probe.createGraphics();
        try {
            g.setFont(bold.deriveFont(40f));
            g.drawString("Émis à Ɛkɔ Ŋ", 10, 60);
        } finally {
            g.dispose();
        }
        LOG.info("Diploma fonts loaded");
    }

    private static Font load(String file) {
        try (InputStream in = DiplomaComposer.class.getResourceAsStream("/fonts/" + file)) {
            if (in == null) {
                throw new IllegalStateException("missing font " + file);
            }
            return Font.createFont(Font.TRUETYPE_FONT, in);
        } catch (FontFormatException | IOException e) {
            throw new IllegalStateException("unreadable font " + file, e);
        }
    }

    /** The full-resolution page of one diploma. The template is not modified. */
    public BufferedImage compose(BufferedImage background, TemplateLayout layout, DiplomaText text) {
        BufferedImage page = new BufferedImage(background.getWidth(), background.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = page.createGraphics();
        try {
            g.drawImage(background, 0, 0, null);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.setColor(INK);
            line(g, page, layout.get(Field.NAME), Style.NAME, text.name());
            line(g, page, layout.get(Field.TITLE), Style.TITLE, text.title());
            text.mention().ifPresent(m -> line(g, page, layout.get(Field.MENTION), Style.MENTION, "Mention " + m));
            line(g, page, layout.get(Field.DATE), Style.DATE, "Délivré le " + date(text.issuedOn()));
            text.holderId().ifPresent(h -> line(g, page, layout.get(Field.HOLDER), Style.HOLDER, "Matricule " + h));
        } finally {
            g.dispose();
        }
        return page;
    }

    /**
     * Where a name may be printed on a page of this layout: the whole line, as fractions of the
     * page (x, y, width, height). The engine keeps a coarse profile of the ink of this zone in the
     * seal, so a name replaced on a real diploma is detected (moteur NameZoneCheck); a name of any
     * length, shrunk or not, always falls inside it, and so does a longer one written in its place.
     */
    public record NameLine(double x, double y, double width, double height) {
    }

    public NameLine nameLine(TemplateLayout layout, int pageWidth, int pageHeight) {
        Position at = layout.get(Field.NAME);
        double room = Math.min(pageWidth * 0.84, 2 * Math.min(at.x(), 1 - at.x()) * pageWidth * 0.96);
        Font font = bold.deriveFont((float) (pageHeight * Style.NAME.share));
        java.awt.font.LineMetrics metrics = font.getLineMetrics("ÉÇgjpqy’", new FontRenderContext(null, true, true));
        // The baseline of compose(): centre y + (ascent - descent) / 2; the zone runs from the
        // accents above the capitals to the descenders, with a small margin.
        double baseline = at.y() * pageHeight + (metrics.getAscent() - metrics.getDescent()) / 2;
        double top = Math.max(0, baseline - metrics.getAscent() * 1.08);
        double bottom = Math.min(pageHeight, baseline + metrics.getDescent() * 1.15);
        double left = Math.max(0, at.x() * pageWidth - room / 2);
        double right = Math.min(pageWidth, at.x() * pageWidth + room / 2);
        return new NameLine(left / pageWidth, top / pageHeight, (right - left) / pageWidth, (bottom - top) / pageHeight);
    }

    /** "1er décembre 2026", "9 décembre 2026": the French way. */
    static String date(LocalDate day) {
        return (day.getDayOfMonth() == 1 ? "1er" : String.valueOf(day.getDayOfMonth())) + " " + DAY.format(day);
    }

    private void line(Graphics2D g, BufferedImage page, Position at, Style style, String value) {
        if (!at.shown()) {
            return;
        }
        value = value.replace('\'', '’');                // typographic apostrophe: N’GUESSAN, d’État
        Font font = (style.face == Font.BOLD ? bold : style.face == Font.ITALIC ? italic : regular)
                .deriveFont((float) (page.getHeight() * style.share));
        if (font.canDisplayUpTo(value) != -1) {
            throw new IllegalArgumentException("character not supported by the diploma font");
        }
        FontRenderContext context = g.getFontRenderContext();
        double room = Math.min(page.getWidth() * 0.84, 2 * Math.min(at.x(), 1 - at.x()) * page.getWidth() * 0.96);
        TextLayout layout = new TextLayout(value, font, context);
        double width = layout.getAdvance();
        if (width > room) {
            float size = (float) (font.getSize2D() * room / width);
            if (size < font.getSize2D() * MIN_SCALE) {
                throw new IllegalArgumentException("text too long for the diploma");
            }
            font = font.deriveFont(size);
            layout = new TextLayout(value, font, context);
            width = layout.getAdvance();
        }
        // Centred on the position: horizontally on the advance, vertically on the cap height.
        float x = (float) (at.x() * page.getWidth() - width / 2);
        float y = (float) (at.y() * page.getHeight() + (layout.getAscent() - layout.getDescent()) / 2);
        layout.draw(g, x, y);
    }

    /**
     * The page reduced to the preview width. Sizes are proportional to the page, so a diploma
     * filled in on the reduced page looks exactly like the full one, ten times faster.
     */
    public static BufferedImage reduced(BufferedImage page) {
        int width = Math.min(PREVIEW_WIDTH, page.getWidth());
        int height = (int) Math.round((double) page.getHeight() * width / page.getWidth());
        BufferedImage small = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = small.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.drawImage(page, 0, 0, width, height, null);
        } finally {
            g.dispose();
        }
        return small;
    }

    /** A small JPEG of a page, for the screens (template editor, promotion preview). */
    public static byte[] preview(BufferedImage page) {
        return jpeg(page.getWidth() > PREVIEW_WIDTH ? reduced(page) : page, 0.85f);
    }

    static byte[] jpeg(BufferedImage image, float quality) {
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (var stream = ImageIO.createImageOutputStream(out)) {
            writer.setOutput(stream);
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(quality);
            writer.write(null, new IIOImage(image, null, null), param);
        } catch (IOException e) {
            throw new UncheckedIOException(e);      // in memory: cannot happen
        } finally {
            writer.dispose();
        }
        return out.toByteArray();
    }

    /** Reads back a background stored by TemplateService (our own lossless PNG). */
    static BufferedImage readBackground(byte[] png) {
        try {
            BufferedImage image = ImageIO.read(new ByteArrayInputStream(png));
            if (image == null) {
                throw new IllegalStateException("stored template unreadable");
            }
            return image;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
