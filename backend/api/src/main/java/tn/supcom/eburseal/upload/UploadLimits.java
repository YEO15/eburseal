package tn.supcom.eburseal.upload;

/**
 * Bounds of every upload. The image bounds are the same as the engine's DocumentImage
 * (moteur module): a file accepted here is always accepted there.
 */
public final class UploadLimits {

    /** 10 MiB: a phone photo is 2 to 8 MiB; also Undertow's default max-post-size. */
    public static final int MAX_BYTES = 10 * 1024 * 1024;

    /** Smallest side, in pixels: below, too few 8x8 blocks for the three layers. */
    public static final int MIN_SIDE = 256;

    /** Largest side, in pixels. */
    public static final int MAX_SIDE = 10_000;

    /** At most 40 million pixels once decoded: no decompression bomb (a small file, a huge image). */
    public static final long MAX_PIXELS = 40_000_000L;

    /** Resolution at which a PDF page will be rasterized (task 1); its size is checked at this DPI. */
    public static final int RASTER_DPI = 300;

    /** Memory PDFBox may use to parse one PDF, in bytes. */
    public static final long PDF_PARSE_MEMORY = 64L * 1024 * 1024;

    private UploadLimits() {
    }
}
