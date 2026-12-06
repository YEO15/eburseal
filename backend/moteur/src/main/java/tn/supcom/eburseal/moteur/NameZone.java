package tn.supcom.eburseal.moteur;

/**
 * Where the holder's name is printed on the page, as fractions of the page (0 to 1), so the same
 * zone applies to the page and to a re-aligned photo of any size.
 *
 * <p>The name is never stored nor signed (privacy, contract v4): EburSeal keeps only a coarse
 * profile of the ink in this zone, inside the encrypted seal ({@link NameZoneCheck}). The zone
 * should cover the whole line where a name may be printed (its full allowed width), so that a
 * longer or shorter name written in its place also changes the profile.
 *
 * @param x      left edge
 * @param y      top edge
 * @param width  width
 * @param height height
 */
public record NameZone(double x, double y, double width, double height) {

    public NameZone {
        if (!(x >= 0 && y >= 0 && width > 0 && height > 0 && x + width <= 1.0 + 1e-9 && y + height <= 1.0 + 1e-9)) {
            throw new IllegalArgumentException("name zone outside the page");
        }
    }

    /** The zone in pixels of a page of {@code width} x {@code height}, never empty, never outside. */
    int[] pixels(int pageWidth, int pageHeight) {
        int left = clamp((int) Math.floor(x * pageWidth), 0, pageWidth - 1);
        int top = clamp((int) Math.floor(y * pageHeight), 0, pageHeight - 1);
        int right = clamp((int) Math.ceil((x + width) * pageWidth), left + 1, pageWidth);
        int bottom = clamp((int) Math.ceil((y + height) * pageHeight), top + 1, pageHeight);
        return new int[] {left, top, right - left, bottom - top};
    }

    /** 4 bytes: each edge on 255 steps, rounded outward (the zone only grows, never cuts the name). */
    byte[] toBytes() {
        int left = (int) Math.floor(x * 255);
        int top = (int) Math.floor(y * 255);
        int right = Math.min(255, (int) Math.ceil((x + width) * 255));
        int bottom = Math.min(255, (int) Math.ceil((y + height) * 255));
        return new byte[] {(byte) left, (byte) top, (byte) right, (byte) bottom};
    }

    /** The zone written by {@link #toBytes()}, or null if those 4 bytes do not describe a zone. */
    static NameZone fromBytes(byte[] bytes, int offset) {
        int left = bytes[offset] & 0xFF;
        int top = bytes[offset + 1] & 0xFF;
        int right = bytes[offset + 2] & 0xFF;
        int bottom = bytes[offset + 3] & 0xFF;
        if (right <= left || bottom <= top) {
            return null;
        }
        return new NameZone(left / 255.0, top / 255.0, (right - left) / 255.0, (bottom - top) / 255.0);
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
