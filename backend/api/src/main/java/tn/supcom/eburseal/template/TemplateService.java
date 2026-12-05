package tn.supcom.eburseal.template;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.transaction.Transactional;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Optional;
import javax.imageio.ImageIO;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import tn.supcom.eburseal.audit.AuditEventType;
import tn.supcom.eburseal.audit.AuditLog;
import tn.supcom.eburseal.audit.AuditOutcome;
import tn.supcom.eburseal.persistence.InstitutionRecord;
import tn.supcom.eburseal.upload.UploadLimits;
import tn.supcom.eburseal.upload.UploadValidator;
import tn.supcom.eburseal.upload.ValidatedUpload;

/**
 * Task 21: the diploma template of each institution, and the pages filled in from it.
 * The institution always comes from the caller's verified token (resources), never from a request.
 *
 * <p>Two kinds of work, kept apart:
 * <ul>
 *   <li>image work (drawing a PDF, filling in a page): static, pure, run by the caller INSIDE
 *       {@code BoundedImaging} (task 27), never in a transaction;</li>
 *   <li>database work: short transactions. Each change writes, in the SAME transaction, its
 *       history line (template_version, append-only) and its audit entry: if the audit log cannot
 *       record it, the change is rolled back (fail-closed).</li>
 * </ul>
 */
@ApplicationScoped
public class TemplateService {

    @PersistenceContext(unitName = "eburseal")
    EntityManager em;

    @Inject
    AuditLog audit;

    /** A background ready to store: lossless RGB PNG, its fingerprint and size. */
    public record Prepared(byte[] png, byte[] sha256, int width, int height) {
    }

    /** What is needed to fill in pages: the stored background and its layout. */
    public record Loaded(byte[] background, TemplateLayout layout) {
    }

    public Optional<TemplateRecord> find(String institutionId) {
        return Optional.ofNullable(em.find(TemplateRecord.class, institutionId));
    }

    /** The background and layout of an institution, to compose pages outside the transaction. */
    public Optional<Loaded> load(String institutionId) {
        return find(institutionId).map(t -> new Loaded(t.background(), layoutOf(t)));
    }

    // ------------------------------------------------------------------ image work (BoundedImaging)

    /**
     * Long side of a stored background, at least: an A4 page at 300 dpi. The engine hides its
     * layers in 8 x 8 blocks of the page; a smaller page would not hold them (task 8 bench: the
     * seal alone needs an A4 page of at least 181 dpi, the watermark and fingerprint need more).
     */
    static final int MIN_LONG_SIDE = 3508;

    /** A validated upload (task 12) made into a stored background. A PDF is drawn at 300 dpi. */
    public static Prepared prepare(ValidatedUpload upload) {
        BufferedImage page = printSize(switch (upload) {
            case ValidatedUpload.Image image -> rgb(image.pixels());
            case ValidatedUpload.Pdf pdf -> rasterize(pdf);
        });
        byte[] png = png(page);
        return new Prepared(png, sha256(png), page.getWidth(), page.getHeight());
    }

    /** Small JPEG of the template filled in with {@code text} (on the reduced page: fast, same look). */
    public static byte[] preview(DiplomaComposer composer, Loaded template, Optional<TemplateLayout> layout,
                                 DiplomaText text) {
        return DiplomaComposer.preview(composer.compose(
                DiplomaComposer.reduced(DiplomaComposer.readBackground(template.background())),
                layout.orElse(template.layout()), text));
    }

    /** Small JPEG of the empty template, for the editor. */
    public static byte[] backgroundPreview(Loaded template) {
        return DiplomaComposer.preview(DiplomaComposer.readBackground(template.background()));
    }

    /**
     * The full page of one diploma, for the issuance route (task 9): call it inside the same
     * {@code BoundedImaging} job as the QR code and the sealing, never on its own thread.
     */
    public static BufferedImage page(DiplomaComposer composer, Loaded template, DiplomaText text) {
        return composer.compose(DiplomaComposer.readBackground(template.background()), template.layout(), text);
    }

    // ------------------------------------------------------------------ database work

    /** Stores a prepared background; the layout is kept, or set to the standard one the first time. */
    @Transactional
    public TemplateRecord replaceBackground(String institutionId, Prepared background, String by,
                                            HttpServletRequest http) {
        if (em.find(InstitutionRecord.class, institutionId) == null) {
            throw new IllegalArgumentException("unknown institution");
        }
        Instant now = Instant.now();
        TemplateRecord record = em.find(TemplateRecord.class, institutionId);
        if (record == null) {
            record = new TemplateRecord(institutionId, background.png(), background.sha256(), background.width(),
                    background.height(), TemplateLayout.standard().toJson().toString(), by, now);
            em.persist(record);
        } else {
            record.replaceBackground(background.png(), background.sha256(), background.width(), background.height(),
                    by, now);
        }
        recordChange(record, "BACKGROUND", by, now, http);
        return record;
    }

    /** Replaces the layout; empty if the institution has no template yet. */
    @Transactional
    public Optional<TemplateRecord> replaceLayout(String institutionId, TemplateLayout layout, String by,
                                                  HttpServletRequest http) {
        TemplateRecord record = em.find(TemplateRecord.class, institutionId);
        if (record == null) {
            return Optional.empty();
        }
        Instant now = Instant.now();
        record.replaceLayout(layout.toJson().toString(), by, now);
        recordChange(record, "LAYOUT", by, now, http);
        return Optional.of(record);
    }

    /** History line, then audit entry, both before the commit: an audit failure rolls the change back. */
    private void recordChange(TemplateRecord record, String change, String by, Instant at, HttpServletRequest http) {
        em.persist(new TemplateVersion(record, change, by, at));
        em.flush();                                   // a refused row fails here, before anything is audited
        audit.record(AuditEventType.TEMPLATE_CHANGE, AuditOutcome.SUCCESS, by, "inst:" + record.institutionId(), http);
    }

    /** The saved layout (always valid: written by us, read strictly again). */
    public static TemplateLayout layoutOf(TemplateRecord record) {
        return TemplateLayout.parse(record.layout())
                .orElseThrow(() -> new IllegalStateException("stored layout unreadable"));
    }

    // ------------------------------------------------------------------ helpers

    private static BufferedImage rasterize(ValidatedUpload.Pdf pdf) {
        try (PDDocument document = UploadValidator.openPdf(pdf.content())) {
            // 300 dpi, or less if the page is unusually large (same pixel budget as task 12).
            double pixelsAt300 = (pdf.widthPt() / 72.0 * UploadLimits.RASTER_DPI) * (pdf.heightPt() / 72.0 * UploadLimits.RASTER_DPI);
            float dpi = (float) Math.min(UploadLimits.RASTER_DPI,
                    UploadLimits.RASTER_DPI * Math.sqrt(UploadLimits.MAX_PIXELS / pixelsAt300));
            return new PDFRenderer(document).renderImageWithDPI(0, dpi, ImageType.RGB);
        } catch (IOException e) {
            throw new IllegalArgumentException("template PDF cannot be drawn", e);
        }
    }

    /**
     * A background smaller than an A4 page at 300 dpi (a template saved as a 150 dpi image, an A5
     * PDF) is enlarged to that size, in proportion, with bicubic interpolation; within the pixel
     * budget of task 12. A larger one is kept as it is.
     */
    static BufferedImage printSize(BufferedImage page) {
        int longSide = Math.max(page.getWidth(), page.getHeight());
        if (longSide >= MIN_LONG_SIDE) {
            return page;
        }
        double scale = Math.min((double) MIN_LONG_SIDE / longSide,
                Math.sqrt((double) UploadLimits.MAX_PIXELS / ((double) page.getWidth() * page.getHeight())));
        int width = (int) Math.round(page.getWidth() * scale);
        int height = (int) Math.round(page.getHeight() * scale);
        BufferedImage large = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = large.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            g.drawImage(page, 0, 0, width, height, null);
        } finally {
            g.dispose();
        }
        return large;
    }

    private static BufferedImage rgb(BufferedImage image) {
        if (image.getType() == BufferedImage.TYPE_INT_RGB) {
            return image;
        }
        BufferedImage rgb = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = rgb.createGraphics();
        try {
            g.drawImage(image, 0, 0, null);
        } finally {
            g.dispose();
        }
        return rgb;
    }

    private static byte[] png(BufferedImage image) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            ImageIO.write(image, "png", out);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }

    static byte[] sha256(byte[] data) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(data);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
