package tn.supcom.eburseal.moteur;

import java.awt.image.BufferedImage;
import java.util.Objects;

/**
 * Peak signal-to-noise ratio between an original page and its marked copy (SR-DIM-04: at least
 * 40 dB, i.e. invisible to the eye). PSNR = 10 log10(255² / MSE), MSE being the mean squared
 * difference over the R, G and B channels of every pixel. Identical pages give +infinity.
 */
public final class Psnr {

    /** Threshold of SR-DIM-04. */
    public static final double MIN_INVISIBLE_DB = 40.0;

    private Psnr() {
    }

    public static double of(DocumentImage original, DocumentImage marked) {
        Objects.requireNonNull(original, "original");
        Objects.requireNonNull(marked, "marked");
        BufferedImage a = original.pixels();
        BufferedImage b = marked.pixels();
        if (a.getWidth() != b.getWidth() || a.getHeight() != b.getHeight()) {
            throw new IllegalArgumentException("pages of different sizes");
        }
        double squares = 0;
        for (int y = 0; y < a.getHeight(); y++) {
            for (int x = 0; x < a.getWidth(); x++) {
                int p = a.getRGB(x, y);
                int q = b.getRGB(x, y);
                for (int shift = 0; shift <= 16; shift += 8) {
                    int d = ((p >> shift) & 0xFF) - ((q >> shift) & 0xFF);
                    squares += d * d;
                }
            }
        }
        if (squares == 0) {
            return Double.POSITIVE_INFINITY;
        }
        double mse = squares / (3.0 * a.getWidth() * a.getHeight());
        return 10 * Math.log10(255.0 * 255.0 / mse);
    }
}