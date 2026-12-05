package tn.supcom.eburseal.upload;

import java.awt.image.BufferedImage;
import java.util.Objects;

/** A file that passed every check. Only {@link UploadValidator} creates one. */
public sealed interface ValidatedUpload {

    FileKind kind();

    /**
     * A PNG or JPEG, already decoded: only the pixels are kept; metadata (EXIF, GPS position,
     * comments) and any data appended to the file are gone. Transparency is flattened onto
     * white (a transparent background would otherwise turn black in the engine's RGB copy).
     */
    record Image(FileKind kind, BufferedImage pixels) implements ValidatedUpload {
        public Image {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(pixels, "pixels");
        }
    }

    /**
     * A one-page PDF without active content, whose page fits the bounds at
     * {@link UploadLimits#RASTER_DPI}. To rasterize it, open it with
     * {@link UploadValidator#openPdf(byte[])} (same memory limit).
     */
    record Pdf(byte[] content, float widthPt, float heightPt) implements ValidatedUpload {
        public Pdf {
            Objects.requireNonNull(content, "content");
            content = content.clone();
        }

        @Override
        public byte[] content() {
            return content.clone();
        }

        @Override
        public FileKind kind() {
            return FileKind.PDF;
        }
    }
}
