package tn.supcom.eburseal.upload;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Iterator;
import java.util.Set;
import java.util.logging.Logger;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.io.MemoryUsageSetting;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;

/**
 * Checks an uploaded file before anything else reads it (task 12). Stateless, thread-safe.
 *
 * <p>Order of the checks: cheapest first, and nothing is decoded before its size is known
 * to be bounded:
 * <ol>
 *   <li>size (0 &lt; n &lt;= {@link UploadLimits#MAX_BYTES}) and format by magic number;</li>
 *   <li>format allowed for the purpose;</li>
 *   <li>images: dimensions read from the HEADER ONLY, checked, and only then the pixels are
 *       decoded (a decompression bomb is refused before allocating anything); metadata are
 *       never parsed; a PNG must end with its IEND chunk (no data hidden after it);</li>
 *   <li>PDF: parsed with a memory limit; refused if encrypted, not exactly one page, too large
 *       once rasterized, or with active content (JavaScript, launch or submit actions,
 *       automatic actions, XFA forms, embedded files, multimedia annotations).</li>
 * </ol>
 */
public final class UploadValidator {

    private static final Logger LOG = Logger.getLogger(UploadValidator.class.getName());

    private static final byte[] PNG_IEND = {0, 0, 0, 0, 'I', 'E', 'N', 'D', (byte) 0xAE, 0x42, 0x60, (byte) 0x82};
    private static final byte[] PDF_EOF = "%%EOF".getBytes(StandardCharsets.US_ASCII);

    /** Actions a diploma may contain: move inside the document, open a web link. Nothing runs. */
    private static final Set<String> SAFE_ACTIONS = Set.of("GoTo", "URI");
    /** Annotations that carry files or media: never in a diploma. */
    private static final Set<String> FORBIDDEN_ANNOTATIONS =
            Set.of("FileAttachment", "Sound", "Movie", "Screen", "RichMedia", "3D");
    private static final int MAX_ACTION_CHAIN = 8;

    /** Reads at most {@code max} bytes of a request body; more is refused without reading the rest. */
    public static byte[] readBounded(InputStream in, int max) throws RejectedUploadException, IOException {
        byte[] content = in.readNBytes(max + 1);
        if (content.length == 0) {
            throw reject(RejectionReason.EMPTY);
        }
        if (content.length > max) {
            throw reject(RejectionReason.TOO_LARGE);
        }
        return content;
    }

    public ValidatedUpload validate(byte[] content, UploadPurpose purpose) throws RejectedUploadException {
        if (content == null || content.length == 0) {
            throw reject(RejectionReason.EMPTY);
        }
        if (content.length > UploadLimits.MAX_BYTES) {
            throw reject(RejectionReason.TOO_LARGE);
        }
        FileKind kind = FileKind.sniff(content).orElseThrow(() -> reject(RejectionReason.UNKNOWN_FORMAT));
        if (!purpose.allows(kind)) {
            throw reject(RejectionReason.FORMAT_NOT_ALLOWED);
        }
        return switch (kind) {
            case PNG, JPEG -> image(content, kind);
            case PDF -> pdf(content);
        };
    }

    /** Opens a validated PDF with the same memory limit (for the rasterization, task 1). */
    public static PDDocument openPdf(byte[] content) throws IOException {
        return Loader.loadPDF(content, "", null, null,
                MemoryUsageSetting.setupMainMemoryOnly(UploadLimits.PDF_PARSE_MEMORY).streamCache);
    }

    // ---------------------------------------------------------------- images

    private static ValidatedUpload image(byte[] content, FileKind kind) throws RejectedUploadException {
        if (kind == FileKind.PNG && !endsWith(content, PNG_IEND)) {
            throw reject(RejectionReason.TRAILING_DATA);
        }
        // The decoder is chosen by US from the magic number, never guessed by ImageIO.
        Iterator<ImageReader> readers = ImageIO.getImageReadersByFormatName(kind == FileKind.PNG ? "png" : "jpeg");
        if (!readers.hasNext()) {
            throw reject(RejectionReason.CORRUPTED);
        }
        ImageReader reader = readers.next();
        try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(content))) {
            if (in == null) {
                throw reject(RejectionReason.CORRUPTED);
            }
            reader.setInput(in, true, true);   // one image, forward only, metadata NOT parsed
            checkSize(reader.getWidth(0), reader.getHeight(0));   // header only: nothing decoded yet
            BufferedImage pixels = reader.read(0);
            if (pixels == null) {
                throw reject(RejectionReason.CORRUPTED);
            }
            checkSize(pixels.getWidth(), pixels.getHeight());
            return new ValidatedUpload.Image(kind, pixels);
        } catch (IOException | RuntimeException e) {
            // Third-party decoder on hostile input: besides IOException, malformed files are known
            // to raise IllegalArgumentException, IndexOutOfBoundsException or
            // NegativeArraySizeException. Errors (OutOfMemoryError...) are NOT caught: the size
            // check above prevents them, and hiding one would hide a real fault.
            throw reject(RejectionReason.CORRUPTED);
        } finally {
            reader.dispose();
        }
    }

    private static void checkSize(long width, long height) throws RejectedUploadException {
        if (width < UploadLimits.MIN_SIDE || height < UploadLimits.MIN_SIDE) {
            throw reject(RejectionReason.IMAGE_TOO_SMALL);
        }
        if (!fits(width, height)) {
            throw reject(RejectionReason.IMAGE_TOO_LARGE);
        }
    }

    private static boolean fits(long width, long height) {
        return width <= UploadLimits.MAX_SIDE && height <= UploadLimits.MAX_SIDE
                && width * height <= UploadLimits.MAX_PIXELS;
    }

    // ---------------------------------------------------------------- PDF

    private static ValidatedUpload pdf(byte[] content) throws RejectedUploadException {
        if (!(startsWith(content, "%PDF-1.") || startsWith(content, "%PDF-2."))) {
            throw reject(RejectionReason.CORRUPTED);
        }
        if (!eofNearEnd(content)) {
            throw reject(RejectionReason.TRAILING_DATA);
        }
        try (PDDocument doc = openPdf(content)) {
            if (doc.isEncrypted()) {
                throw reject(RejectionReason.PDF_ENCRYPTED);
            }
            if (doc.getNumberOfPages() != 1) {
                throw reject(RejectionReason.PDF_PAGE_COUNT);
            }
            checkCatalog(doc.getDocumentCatalog().getCOSObject());
            PDPage page = doc.getPage(0);
            checkPage(page.getCOSObject());
            PDRectangle box = page.getMediaBox();
            float w = box.getWidth();
            float h = box.getHeight();
            if (!(w > 0 && h > 0)) {
                throw reject(RejectionReason.PDF_PAGE_SIZE);
            }
            if (page.getRotation() % 180 != 0) {
                float t = w;
                w = h;
                h = t;
            }
            long px = Math.round(w / 72.0 * UploadLimits.RASTER_DPI);
            long py = Math.round(h / 72.0 * UploadLimits.RASTER_DPI);
            if (px < UploadLimits.MIN_SIDE || py < UploadLimits.MIN_SIDE || !fits(px, py)) {
                throw reject(RejectionReason.PDF_PAGE_SIZE);
            }
            return new ValidatedUpload.Pdf(content, w, h);
        } catch (InvalidPasswordException e) {
            throw reject(RejectionReason.PDF_ENCRYPTED);
        } catch (IOException | RuntimeException e) {
            // Same reasoning as for images: PDFBox on hostile input. Errors are not caught.
            throw reject(RejectionReason.CORRUPTED);
        }
    }

    private static void checkCatalog(COSDictionary catalog) throws RejectedUploadException {
        if (catalog.containsKey(COSName.AA)) {
            throw reject(RejectionReason.PDF_ACTIVE_CONTENT);          // automatic actions (open, close, print)
        }
        COSBase open = deref(catalog.getDictionaryObject(COSName.OPEN_ACTION));
        if (open instanceof COSDictionary action) {                   // an array is a plain destination
            checkAction(action, 0);
        }
        COSBase names = deref(catalog.getDictionaryObject(COSName.NAMES));
        if (names instanceof COSDictionary n) {
            if (n.containsKey(COSName.JAVA_SCRIPT)) {
                throw reject(RejectionReason.PDF_ACTIVE_CONTENT);
            }
            if (n.containsKey(COSName.EMBEDDED_FILES)) {
                throw reject(RejectionReason.PDF_EMBEDDED_FILES);
            }
        }
        COSBase form = deref(catalog.getDictionaryObject(COSName.ACRO_FORM));
        if (form instanceof COSDictionary f && f.containsKey(COSName.XFA)) {
            throw reject(RejectionReason.PDF_ACTIVE_CONTENT);          // XFA forms carry scripts
        }
    }

    private static void checkPage(COSDictionary page) throws RejectedUploadException {
        if (page.containsKey(COSName.AA)) {
            throw reject(RejectionReason.PDF_ACTIVE_CONTENT);
        }
        COSBase annots = deref(page.getDictionaryObject(COSName.ANNOTS));
        if (!(annots instanceof COSArray array)) {
            return;
        }
        for (int i = 0; i < array.size(); i++) {
            if (!(deref(array.get(i)) instanceof COSDictionary annot)) {
                continue;
            }
            String subtype = annot.getNameAsString(COSName.SUBTYPE);
            if (subtype != null && FORBIDDEN_ANNOTATIONS.contains(subtype)) {
                throw reject(RejectionReason.PDF_EMBEDDED_FILES);
            }
            if (annot.containsKey(COSName.AA)) {
                throw reject(RejectionReason.PDF_ACTIVE_CONTENT);
            }
            if (deref(annot.getDictionaryObject(COSName.A)) instanceof COSDictionary action) {
                checkAction(action, 0);
            }
        }
    }

    /** Only GoTo and URI, including every action chained after it (/Next). */
    private static void checkAction(COSDictionary action, int depth) throws RejectedUploadException {
        if (depth > MAX_ACTION_CHAIN || !SAFE_ACTIONS.contains(action.getNameAsString(COSName.S))) {
            throw reject(RejectionReason.PDF_ACTIVE_CONTENT);
        }
        COSBase next = deref(action.getDictionaryObject(COSName.NEXT));
        if (next instanceof COSDictionary d) {
            checkAction(d, depth + 1);
        } else if (next instanceof COSArray a) {
            for (int i = 0; i < a.size(); i++) {
                if (deref(a.get(i)) instanceof COSDictionary d) {
                    checkAction(d, depth + 1);
                } else {
                    throw reject(RejectionReason.PDF_ACTIVE_CONTENT);
                }
            }
        }
    }

    private static COSBase deref(COSBase base) {
        return base instanceof COSObject o ? o.getObject() : base;
    }

    // ---------------------------------------------------------------- helpers

    private static boolean startsWith(byte[] content, String prefix) {
        byte[] p = prefix.getBytes(StandardCharsets.US_ASCII);
        return content.length >= p.length && Arrays.equals(content, 0, p.length, p, 0, p.length);
    }

    private static boolean endsWith(byte[] content, byte[] suffix) {
        int from = content.length - suffix.length;
        return from >= 0 && Arrays.equals(content, from, content.length, suffix, 0, suffix.length);
    }

    /** "%%EOF" in the last 1024 bytes: nothing big is appended after the end of the PDF. */
    private static boolean eofNearEnd(byte[] content) {
        int start = Math.max(0, content.length - 1024);
        for (int i = content.length - PDF_EOF.length; i >= start; i--) {
            if (Arrays.equals(content, i, i + PDF_EOF.length, PDF_EOF, 0, PDF_EOF.length)) {
                return true;
            }
        }
        return false;
    }

    private static RejectedUploadException reject(RejectionReason reason) {
        LOG.info("Upload rejected: " + reason);
        return new RejectedUploadException(reason);
    }
}
