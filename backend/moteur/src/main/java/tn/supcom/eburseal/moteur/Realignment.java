package tn.supcom.eburseal.moteur;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Task 6 (SR-DIM-04), first version: brings a RESIZED page back to the size it was sealed at.
 *
 * <p>The secret order of the blocks depends on the number of 8x8 blocks of the page, so a page
 * read at another size (a screenshot, a PDF drawn at another resolution, an image saved smaller)
 * gives other blocks and no seal. Every issued page has a long side of {@value #A4_LONG_SIDE}
 * pixels (an A4 page at 300 dpi: the templates are brought to that size, task 21). A picture of
 * another size is therefore resized, in proportion, so that its long side is that size again.
 *
 * <p>The short side is known only to the nearest pixel, and one pixel can change the number of
 * blocks: the rounded size is tried first, then one block less and one block more. At most
 * {@value #MAX_CANDIDATES} more attempts, so the cost stays bounded (task 27).
 *
 * <p>Not covered (limits, written in the design document, task 28): a page cut or shifted (a
 * photo with margins or a cropped scan), a rotated page, a photo in perspective. Those need a
 * reference pattern (platform key SYNC_PATTERN) and stay UNDETERMINED: fail-closed, never
 * AUTHENTIC by mistake.
 */
public final class Realignment {

    /** Long side of every issued page: an A4 page at 300 dpi. */
    public static final int A4_LONG_SIDE = 3508;
    /** Attempts after the picture as it is: rounded short side, one block less, one block more. */
    static final int MAX_CANDIDATES = 3;

    private Realignment() {
    }

    /**
     * The pictures to try after {@code photo} itself, brought to a long side of {@code longSide}.
     * Empty if the photo already has that long side (it was read as it is) or if a candidate
     * would be outside the bounds of {@link DocumentImage}.
     */
    public static List<DocumentImage> candidates(DocumentImage photo, int longSide) {
        Objects.requireNonNull(photo, "photo");
        int width = photo.pixels().getWidth();
        int height = photo.pixels().getHeight();
        boolean landscape = width >= height;
        int longNow = landscape ? width : height;
        int shortNow = landscape ? height : width;
        List<DocumentImage> candidates = new ArrayList<>(MAX_CANDIDATES);
        if (longNow == longSide) {
            return candidates;
        }
        int shortSide = (int) Math.round((double) shortNow * longSide / longNow);
        for (int delta : new int[] {0, -Dct8x8.N, Dct8x8.N}) {
            int other = shortSide + delta;
            if (other < DocumentImage.MIN_SIDE || other > longSide) {
                continue;
            }
            int w = landscape ? longSide : other;
            int h = landscape ? other : longSide;
            if ((long) w * h > DocumentImage.MAX_PIXELS) {
                continue;
            }
            candidates.add(new DocumentImage(resize(photo.pixels(), w, h)));
        }
        return candidates;
    }

    /** {@code image} drawn at {@code width} x {@code height}, bicubic (a new image, RGB). */
    static BufferedImage resize(BufferedImage image, int width, int height) {
        BufferedImage out = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.drawImage(image, 0, 0, width, height, null);
        } finally {
            g.dispose();
        }
        return out;
    }
}
