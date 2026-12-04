package tn.supcom.eburseal.moteur;

import java.awt.image.BufferedImage;
import java.util.Objects;

/**
 * A page or a photo given to the engine. The bounds are checked here, so no image too small,
 * too large or degenerate can reach the engine, whatever the caller (defence in depth: the
 * uploaded file itself is validated before, task 12).
 *
 * <p>The engine never modifies {@code pixels}: it works on a copy and returns a new image.
 */
public record DocumentImage(BufferedImage pixels) {

    /** Smallest side: below, there are too few 8x8 blocks to carry three layers. */
    public static final int MIN_SIDE = 256;

    /** Largest side (an A4 page at 600 DPI is 4961 x 7016). */
    public static final int MAX_SIDE = 10_000;

    /** At most 40 million pixels: bounds memory and time per document (task 27). */
    public static final long MAX_PIXELS = 40_000_000L;

    public DocumentImage {
        Objects.requireNonNull(pixels, "pixels");
        int w = pixels.getWidth();
        int h = pixels.getHeight();
        if (w < MIN_SIDE || h < MIN_SIDE || w > MAX_SIDE || h > MAX_SIDE) {
            throw new IllegalArgumentException("image side out of bounds");
        }
        if ((long) w * h > MAX_PIXELS) {
            throw new IllegalArgumentException("image has too many pixels");
        }
    }
}
