package tn.supcom.eburseal.moteur;

import java.awt.image.BufferedImage;
import java.util.Objects;

/**
 * The luminance (brightness) of a page, cut into 8x8 blocks for the DCT.
 *
 * <p>Why luminance only: the eye is less sensitive to small changes of brightness spread over a
 * block than to colour changes, and JPEG keeps luminance at full resolution (it subsamples the
 * colour), so marks hidden there survive compression better.
 *
 * <p>Luminance is Y = 0.299 R + 0.587 G + 0.114 B (ITU-R BT.601, the JPEG definition). A change
 * of luminance is written back by adding the SAME amount to R, G and B: Y moves by exactly that
 * amount and the colour (Cb, Cr) does not change. A page whose luminance was not modified is
 * therefore rebuilt pixel for pixel.
 *
 * <p>Only whole blocks are used: the last {@code width % 8} columns and {@code height % 8} rows
 * are never modified. Not thread-safe (it holds working data): one instance per document.
 */
public final class LumaBlocks {

    private final BufferedImage original;
    private final int width;
    private final int height;
    private final double[] luma;

    private LumaBlocks(BufferedImage original) {
        this.original = original;
        this.width = original.getWidth();
        this.height = original.getHeight();
        this.luma = new double[width * height];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                luma[y * width + x] = luminance(original.getRGB(x, y));
            }
        }
    }

    /** Reads the luminance of {@code page}; the page itself is never modified. */
    public static LumaBlocks of(DocumentImage page) {
        Objects.requireNonNull(page, "page");
        return new LumaBlocks(page.pixels());
    }

    /** Number of whole blocks per row. */
    public int blocksX() {
        return width / Dct8x8.N;
    }

    /** Number of whole blocks per column. */
    public int blocksY() {
        return height / Dct8x8.N;
    }

    /** Copy of the 64 luminance samples of block ({@code bx}, {@code by}), row-major. */
    public double[] block(int bx, int by) {
        checkBlock(bx, by);
        double[] samples = new double[Dct8x8.SIZE];
        for (int y = 0; y < Dct8x8.N; y++) {
            System.arraycopy(luma, (by * Dct8x8.N + y) * width + bx * Dct8x8.N, samples, y * Dct8x8.N, Dct8x8.N);
        }
        return samples;
    }

    /** Replaces the 64 luminance samples of block ({@code bx}, {@code by}). */
    public void setBlock(int bx, int by, double[] samples) {
        checkBlock(bx, by);
        Objects.requireNonNull(samples, "samples");
        if (samples.length != Dct8x8.SIZE) {
            throw new IllegalArgumentException("a block has exactly 64 values");
        }
        for (int y = 0; y < Dct8x8.N; y++) {
            System.arraycopy(samples, y * Dct8x8.N, luma, (by * Dct8x8.N + y) * width + bx * Dct8x8.N, Dct8x8.N);
        }
    }

    /**
     * A NEW page: the original colours, with each pixel's brightness moved by the change made
     * to its luminance (same shift on R, G and B, clamped to 0..255). The original is untouched.
     */
    public DocumentImage toImage() {
        BufferedImage out = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int rgb = original.getRGB(x, y);
                int shift = (int) Math.round(luma[y * width + x] - luminance(rgb));
                out.setRGB(x, y, shift == 0 ? rgb : shifted(rgb, shift));
            }
        }
        return new DocumentImage(out);
    }

    static double luminance(int rgb) {
        int r = (rgb >> 16) & 0xFF;
        int g = (rgb >> 8) & 0xFF;
        int b = rgb & 0xFF;
        return 0.299 * r + 0.587 * g + 0.114 * b;
    }

    private static int shifted(int rgb, int shift) {
        int r = clamp(((rgb >> 16) & 0xFF) + shift);
        int g = clamp(((rgb >> 8) & 0xFF) + shift);
        int b = clamp((rgb & 0xFF) + shift);
        return (r << 16) | (g << 8) | b;
    }

    private static int clamp(int value) {
        return Math.max(0, Math.min(255, value));
    }

    private void checkBlock(int bx, int by) {
        if (bx < 0 || by < 0 || bx >= blocksX() || by >= blocksY()) {
            throw new IndexOutOfBoundsException("no such block");
        }
    }
}