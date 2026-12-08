package tn.supcom.eburseal.qr;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import java.awt.Rectangle;
import java.awt.image.BufferedImage;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * Task 21: prints on a diploma page the QR code of its public page, https://www.eburseal.me/d/{id}.
 *
 * <p>Called by the issuance route (task 9) BEFORE {@code DissimulationEngine.seal()}: stamped after,
 * the QR code would erase the invisible marks under it. The QR code only GUIDES the recruiter
 * to the registry: it can be copied onto a forged page, so the verdict is always the one of the
 * photo (invisible marks), never the QR code.
 *
 * <p>Robustness:
 * <ul>
 *   <li>error correction Q (25 % of the code can be damaged: the engine may slightly alter it);</li>
 *   <li>the code goes in the emptiest corner of the page (least ink), so that it never hides a
 *       signature or a stamp of the institution;</li>
 *   <li>drawn pixel by pixel, without fonts or a graphics environment (headless server).</li>
 * </ul>
 * The input page is never modified: a copy is returned, with the area the code covers.
 */
@ApplicationScoped
public class VerificationQr {

    /** Address of the public site, e.g. https://www.eburseal.me (set by deploy.sh / secrets). */
    public static final String SITE_PROPERTY = "eburseal.site.url";
    static final String DEFAULT_SITE = "https://www.eburseal.me";

    private static final Pattern SITE = Pattern.compile("https://[a-z0-9]([a-z0-9.-]{0,251}[a-z0-9])?(:[0-9]{1,5})?");
    /** The QR code and its white margin take about this share of the page width. */
    private static final double SHARE_OF_WIDTH = 0.10;
    /** White margin around the code, in modules (4 is the minimum of the standard). */
    private static final int QUIET_ZONE = 4;
    private static final int MIN_MODULE_PIXELS = 3;
    /** A corner is "empty" below this share of dark pixels. */
    private static final double EMPTY_CORNER = 0.01;

    /** The stamped copy, and where the code is (the engine can avoid that area). */
    public record Stamped(BufferedImage image, Rectangle area) {
    }

    private String site;

    @PostConstruct
    void init() {
        site = site(System::getProperty);
    }

    /** Stamps the QR code of {@code diplomaId}'s public page on a copy of {@code page}. */
    public Stamped stamp(BufferedImage page, UUID diplomaId) {
        return stamp(page, link(site, diplomaId));
    }

    static String site(Function<String, String> properties) {
        String value = properties.apply(SITE_PROPERTY);
        if (value == null || value.isBlank()) {
            return DEFAULT_SITE;
        }
        if (!SITE.matcher(value).matches()) {
            throw new IllegalStateException(SITE_PROPERTY + " must be https://<host>[:port], without path");
        }
        return value;
    }

    /** The address in the QR code: the site and the diploma's id, nothing else (no personal data). */
    static String link(String site, UUID diplomaId) {
        return site + "/d/" + diplomaId;
    }

    static Stamped stamp(BufferedImage page, String link) {
        BitMatrix code = encode(link);
        int modules = code.getWidth() + 2 * QUIET_ZONE;
        int module = Math.max(MIN_MODULE_PIXELS, (int) (page.getWidth() * SHARE_OF_WIDTH / modules));
        int side = modules * module;
        int margin = Math.max(module, (int) (Math.min(page.getWidth(), page.getHeight()) * 0.03));
        if (side + 2 * margin > page.getWidth() / 2 || side + 2 * margin > page.getHeight() / 2) {
            throw new IllegalArgumentException("page too small for the verification code");
        }
        Rectangle area = place(page, side, margin, 3 * module);

        BufferedImage copy = new BufferedImage(page.getWidth(), page.getHeight(), BufferedImage.TYPE_INT_RGB);
        java.awt.Graphics2D g = copy.createGraphics();
        try {
            g.drawImage(page, 0, 0, null);          // headless: no font, no screen involved
        } finally {
            g.dispose();
        }
        int white = 0xFFFFFF;
        int black = 0x000000;
        for (int y = 0; y < side; y++) {
            int my = y / module - QUIET_ZONE;
            for (int x = 0; x < side; x++) {
                int mx = x / module - QUIET_ZONE;
                boolean dark = mx >= 0 && my >= 0 && mx < code.getWidth() && my < code.getHeight() && code.get(mx, my);
                copy.setRGB(area.x + x, area.y + y, dark ? black : white);
            }
        }
        return new Stamped(copy, area);
    }

    private static BitMatrix encode(String link) {
        try {
            return new QRCodeWriter().encode(link, BarcodeFormat.QR_CODE, 0, 0, Map.of(
                    EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.Q,
                    EncodeHintType.CHARACTER_SET, "ISO-8859-1",
                    EncodeHintType.MARGIN, 0));
        } catch (WriterException e) {
            throw new IllegalArgumentException("link cannot be encoded", e);
        }
    }

    /**
     * Where the code goes. From each corner (bottom right, bottom left, top right, top left), it
     * moves inwards along the diagonal until it finds a square with no ink around it, so that it
     * never covers the frame of the diploma, a signature or a stamp. The first corner that has one
     * wins (the closest to its edge); if none has, the position with the least ink is used.
     */
    static Rectangle place(BufferedImage page, int side, int margin, int pad) {
        int maxInset = Math.min(page.getWidth(), page.getHeight()) / 4;
        int step = Math.max(2, pad);
        Rectangle best = null;
        double bestInk = Double.MAX_VALUE;
        for (int corner = 0; corner < 4; corner++) {
            for (int inset = margin; inset <= maxInset; inset += step) {
                int x = corner % 2 == 0 ? page.getWidth() - inset - side : inset;
                int y = corner < 2 ? page.getHeight() - inset - side : inset;
                Rectangle area = new Rectangle(x, y, side, side);
                Rectangle surroundings = new Rectangle(x - pad, y - pad, side + 2 * pad, side + 2 * pad)
                        .intersection(new Rectangle(0, 0, page.getWidth(), page.getHeight()));
                double ink = ink(page, surroundings);
                if (ink < EMPTY_CORNER) {
                    return area;
                }
                if (ink < bestInk) {
                    bestInk = ink;
                    best = area;
                }
            }
        }
        return best;
    }

    /** Share of dark pixels (luminance below 50 %), sampled every 2 pixels. */
    static double ink(BufferedImage page, Rectangle area) {
        int dark = 0;
        int total = 0;
        for (int y = area.y; y < area.y + area.height; y += 2) {
            for (int x = area.x; x < area.x + area.width; x += 2) {
                int rgb = page.getRGB(x, y);
                int luma = (299 * ((rgb >> 16) & 0xFF) + 587 * ((rgb >> 8) & 0xFF) + 114 * (rgb & 0xFF)) / 1000;
                if (luma < 128) {
                    dark++;
                }
                total++;
            }
        }
        return total == 0 ? 0 : (double) dark / total;
    }
}
