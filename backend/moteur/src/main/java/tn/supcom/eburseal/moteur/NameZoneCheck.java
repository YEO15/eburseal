package tn.supcom.eburseal.moteur;

import java.util.Arrays;
import java.util.Objects;

/**
 * Detects a name replaced on a real diploma, without storing the name.
 *
 * <p>The holder's name is not signed (privacy, contract v4). Without this check, a forger could
 * take a classmate's genuine diploma and print his own name in its place: the seal and the
 * watermark, spread over the whole page, would still be read, and the verdict would be AUTHENTIC.
 *
 * <p>At sealing, the zone of the name is cut into {@value #COLUMNS} vertical strips; the amount of
 * ink in each strip, relative to the paper and to the darkest strip, is kept on 4 bits. This profile (24 bytes) and the
 * zone (4 bytes) travel inside the encrypted seal: nobody can read or forge them without the
 * platform key, and the name cannot be read back from them. At verification the same profile is
 * measured on the photo and compared strip by strip: JPEG, resizing, printing or a scan change
 * every strip a little; another name moves ink between strips and changes some a lot. The photo
 * is compared at small shifts around the zone (re-alignment is never exact to the pixel).
 *
 * <p>Three answers: PRESENT (difference up to {@value #MAX_STRIP_DIFFERENCE}), ABSENT (from
 * {@value #MIN_FORGED_DIFFERENCE}, verdict FORGED) and, in between, UNREADABLE (verdict
 * UNDETERMINED): a stain or a stroke across an honest name must never accuse its holder.
 *
 * <p>Known limits:
 * <ul>
 *   <li>a change that keeps every strip's ink, such as an accent removed or a vowel swapped for
 *       one of the same width (Fatoumata / Fatoumato), is not seen; it does not let anyone use
 *       another person's diploma, which needs another name;</li>
 *   <li>the check stops a naive replacement, not an adaptive forger: holding the original page,
 *       he can measure the original name's profile himself (the name is printed in clear) and pad
 *       the strips of his own name with faint marks until the one-dimensional profile matches.
 *       A two-dimensional grid would resist better but needs more bytes than the seal has left
 *       (the largest seal leaves 3 spare bytes in its 4 codewords).</li>
 * </ul>
 */
public final class NameZoneCheck {

    /** Vertical strips of the zone. */
    public static final int COLUMNS = 48;
    /** Bytes kept in the seal: the zone (4) and the profile (48 x 4 bits). */
    public static final int BYTES = 4 + COLUMNS / 2;
    /**
     * A strip that differs by more than this (out of 15), after fitting, means another name.
     * Measured (task 8 bench, 8 names): real diplomas after JPEG 50, resizing to 50 %, print and
     * scan or a 14-pixel shift stay under 0.82; a name replaced, even by a close one (Marie-Laure /
     * Marie-Louise, Mariam / Marian), is at 4.0 or more.
     */
    static final double MAX_STRIP_DIFFERENCE = 2.0;
    /**
     * From this difference on, the name is ABSENT (verdict FORGED, which accuses the holder, so
     * it needs clear evidence). Between {@link #MAX_STRIP_DIFFERENCE} and this value the zone is
     * UNREADABLE (verdict UNDETERMINED): a coffee stain, a pen stroke or a stamp across an honest
     * holder's name may land there, never on FORGED.
     */
    static final double MIN_FORGED_DIFFERENCE = 3.5;
    /** Shifts tried around the zone, in thousandths of the page width and height. */
    static final int SEARCH_X = 4;
    static final int SEARCH_Y = 4;
    /**
     * Below this ink in its darkest strip (luma steps under the paper, mean of the strip), a zone
     * holds no text: only the grain of the paper or of the security background.
     */
    static final double MIN_RAW_INK = 4.0;
    /**
     * Only pixels darker than the paper by more than this count as ink: the grain of the paper or
     * of a light security background stays under it, printed text is far beyond it.
     */
    static final int NOISE_FLOOR = 24;
    /** Below this total ink (sum of the profile), the zone is too empty to judge. */
    static final int MIN_INK = 12;

    private NameZoneCheck() {
    }

    /** The bytes to hide in the seal, measured on the page about to be sealed. */
    public static byte[] measure(DocumentImage page, NameZone zone) {
        Objects.requireNonNull(page, "page");
        Objects.requireNonNull(zone, "zone");
        // Measured on the zone as stored (4 bytes, rounded outward), the very zone compare() reads
        // back: measured on the exact zone, the strips were a few pixels apart from the ones read
        // at verification, and the difference depended on the font (Times on Windows: UNREADABLE).
        byte[] stored = zone.toBytes();
        int[] profile = profile(page, NameZone.fromBytes(stored, 0));
        byte[] out = new byte[BYTES];
        System.arraycopy(stored, 0, out, 0, 4);
        for (int i = 0; i < COLUMNS; i += 2) {
            out[4 + i / 2] = (byte) ((profile[i] << 4) | profile[i + 1]);
        }
        return out;
    }

    /**
     * PRESENT: the name zone of {@code photo} matches the sealed profile; ABSENT: it does not
     * (the name was changed); UNREADABLE: the stored bytes are not a profile, or there is too
     * little ink to judge.
     */
    public static MarkReading compare(DocumentImage photo, byte[] stored) {
        Objects.requireNonNull(photo, "photo");
        if (stored == null || stored.length != BYTES) {
            return MarkReading.UNREADABLE;
        }
        NameZone zone = NameZone.fromBytes(stored, 0);
        if (zone == null) {
            return MarkReading.UNREADABLE;
        }
        int[] expected = new int[COLUMNS];
        for (int i = 0; i < COLUMNS; i += 2) {
            expected[i] = (stored[4 + i / 2] >> 4) & 0x0F;
            expected[i + 1] = stored[4 + i / 2] & 0x0F;
        }
        double distance = bestDistance(expected, photo, zone);
        if (distance <= MAX_STRIP_DIFFERENCE) {
            return judge(expected);
        }
        return distance >= MIN_FORGED_DIFFERENCE ? MarkReading.ABSENT : MarkReading.UNREADABLE;
    }

    private static MarkReading judge(int[] expected) {
        return Arrays.stream(expected).sum() >= MIN_INK ? MarkReading.PRESENT : MarkReading.UNREADABLE;
    }

    /**
     * Largest difference between two strips, after fitting the photo's profile to the sealed one
     * (least squares: a photo or a print is paler or darker as a whole; that alone is not a forgery).
     */
    static double distance(int[] expected, double[] seen) {
        double dot = 0;
        double norm = 0;
        for (int i = 0; i < COLUMNS; i++) {
            dot += expected[i] * seen[i];
            norm += seen[i] * seen[i];
        }
        if (norm <= 0) {
            return Arrays.stream(expected).sum() == 0 ? 0 : Double.POSITIVE_INFINITY;
        }
        double scale = dot / norm;
        double worst = 0;
        for (int i = 0; i < COLUMNS; i++) {
            worst = Math.max(worst, Math.abs(expected[i] - seen[i] * scale));
        }
        return worst;
    }

    /** The sealed profile: each strip's ink relative to the darkest strip, on 0 to 15. */
    static int[] profile(DocumentImage page, NameZone zone) {
        double[] raw = rawProfile(page, zone);
        double max = Arrays.stream(raw).max().orElse(0);
        int[] out = new int[COLUMNS];
        for (int i = 0; i < COLUMNS; i++) {
            out[i] = max < MIN_RAW_INK ? 0 : (int) Math.round(15.0 * raw[i] / max);
        }
        return out;
    }

    /** Ink of each strip, in luma steps below the paper (mean over the strip). */
    static double[] rawProfile(DocumentImage page, NameZone zone) {
        return Shifted.of(page, zone, 0, 0).profile(0, 0);
    }

    /**
     * The zone read with a margin around it, so the profile can be measured a few pixels off:
     * a photo re-aligned by task 6 is never placed to the pixel.
     */
    private record Shifted(int[] luma, int stride, int marginX, int marginY, int width, int height, int paper) {

        static Shifted of(DocumentImage page, NameZone zone, int marginX, int marginY) {
            int pageWidth = page.pixels().getWidth();
            int pageHeight = page.pixels().getHeight();
            int[] r = zone.pixels(pageWidth, pageHeight);
            int left = r[0] - marginX;
            int top = r[1] - marginY;
            int stride = r[2] + 2 * marginX;
            int rows = r[3] + 2 * marginY;
            int[] luma = new int[stride * rows];
            java.util.Arrays.fill(luma, -1);                        // outside the page: no pixel
            int x0 = Math.max(0, left);
            int y0 = Math.max(0, top);
            int x1 = Math.min(pageWidth, left + stride);
            int y1 = Math.min(pageHeight, top + rows);
            if (x1 > x0 && y1 > y0) {
                int[] rgb = page.pixels().getRGB(x0, y0, x1 - x0, y1 - y0, null, 0, x1 - x0);
                for (int y = y0; y < y1; y++) {
                    for (int x = x0; x < x1; x++) {
                        int p = rgb[(y - y0) * (x1 - x0) + (x - x0)];
                        luma[(y - top) * stride + (x - left)] =
                                (299 * ((p >> 16) & 0xFF) + 587 * ((p >> 8) & 0xFF) + 114 * (p & 0xFF)) / 1000;
                    }
                }
            }
            Shifted shifted = new Shifted(luma, stride, marginX, marginY, r[2], r[3], 255);
            return new Shifted(luma, stride, marginX, marginY, r[2], r[3], shifted.paperLevel());
        }

        /** The 90th percentile of brightness in the zone itself (most of a name line is paper). */
        private int paperLevel() {
            int[] histogram = new int[256];
            long total = 0;
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    int v = luma[(y + marginY) * stride + x + marginX];
                    if (v >= 0) {
                        histogram[v]++;
                        total++;
                    }
                }
            }
            long target = (long) Math.ceil(total * 0.90);
            long seen = 0;
            for (int v = 0; v < 256; v++) {
                seen += histogram[v];
                if (seen >= target && total > 0) {
                    return v;
                }
            }
            return 255;
        }

        double[] profile(int dx, int dy) {
            double[] ink = new double[COLUMNS];
            long[] count = new long[COLUMNS];
            for (int y = 0; y < height; y++) {
                int row = (y + marginY + dy) * stride + marginX + dx;
                for (int x = 0; x < width; x++) {
                    int v = luma[row + x];
                    int strip = (int) ((long) x * COLUMNS / width);
                    if (v >= 0) {
                        ink[strip] += Math.max(0, paper - v - NOISE_FLOOR);
                    }
                    count[strip]++;
                }
            }
            for (int i = 0; i < COLUMNS; i++) {
                ink[i] = count[i] == 0 ? 0 : ink[i] / count[i];
            }
            return ink;
        }
    }

    /**
     * The smallest distance between the sealed profile and the photo's, over small shifts of the
     * zone (up to {@value #SEARCH_X} x {@value #SEARCH_Y} thousandths of the page): a real diploma
     * matches at one of them, another name at none.
     */
    static double bestDistance(int[] expected, DocumentImage photo, NameZone zone) {
        int marginX = (int) Math.ceil(photo.pixels().getWidth() * SEARCH_X / 1000.0);
        int marginY = (int) Math.ceil(photo.pixels().getHeight() * SEARCH_Y / 1000.0);
        Shifted area = Shifted.of(photo, zone, marginX, marginY);
        int stepX = Math.max(1, marginX / 4);
        int stepY = Math.max(1, marginY / 2);
        double best = Double.POSITIVE_INFINITY;
        for (int dy = -marginY; dy <= marginY; dy += stepY) {
            for (int dx = -marginX; dx <= marginX; dx += stepX) {
                best = Math.min(best, distance(expected, area.profile(dx, dy)));
            }
        }
        return best;
    }

}
