package tn.supcom.eburseal.template;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.transaction.Transactional;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.util.Optional;
import javax.imageio.ImageIO;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import tn.supcom.eburseal.persistence.InstitutionRecord;
import tn.supcom.eburseal.upload.UploadLimits;
import tn.supcom.eburseal.upload.UploadValidator;
import tn.supcom.eburseal.upload.ValidatedUpload;

/**
 * Task 21: the diploma template of each institution, and the pages filled in from it.
 * The institution always comes from the caller's verified token (resources), never from a request.
 */
@ApplicationScoped
public class TemplateService {

    @PersistenceContext(unitName = "eburseal")
    EntityManager em;

    @Inject
    DiplomaComposer composer;

    /** The template of an institution, if it has one. */
    public Optional<TemplateRecord> find(String institutionId) {
        return Optional.ofNullable(em.find(TemplateRecord.class, institutionId));
    }

    /**
     * Replaces the background (a validated upload, task 12). A PDF is rasterized at 300 dpi;
     * every background is stored as a lossless RGB PNG. The layout is kept, or set to the
     * standard one for a first template.
     */
    @Transactional
    public TemplateRecord replaceBackground(String institutionId, ValidatedUpload upload, String by) {
        if (em.find(InstitutionRecord.class, institutionId) == null) {
            throw new IllegalArgumentException("unknown institution");
        }
        BufferedImage page = switch (upload) {
            case ValidatedUpload.Image image -> rgb(image.pixels());
            case ValidatedUpload.Pdf pdf -> rasterize(pdf);
        };
        byte[] png = png(page);
        Instant now = Instant.now();
        TemplateRecord record = em.find(TemplateRecord.class, institutionId);
        if (record == null) {
            record = new TemplateRecord(institutionId, png, page.getWidth(), page.getHeight(),
                    TemplateLayout.standard().toJson().toString(), by, now);
            em.persist(record);
        } else {
            record.replaceBackground(png, page.getWidth(), page.getHeight(), by, now);
        }
        return record;
    }

    /** Replaces the layout; empty if the institution has no template yet. */
    @Transactional
    public Optional<TemplateRecord> replaceLayout(String institutionId, TemplateLayout layout, String by) {
        TemplateRecord record = em.find(TemplateRecord.class, institutionId);
        if (record == null) {
            return Optional.empty();
        }
        record.replaceLayout(layout.toJson().toString(), by, Instant.now());
        return Optional.of(record);
    }

    /** The saved layout (always valid: written by us, read strictly again). */
    public static TemplateLayout layoutOf(TemplateRecord record) {
        return TemplateLayout.parse(record.layout())
                .orElseThrow(() -> new IllegalStateException("stored layout unreadable"));
    }

    /** The full page of one diploma, for the issuance route (task 9). */
    public Optional<BufferedImage> compose(String institutionId, DiplomaText text) {
        return find(institutionId).map(t -> composer.compose(DiplomaComposer.readBackground(t.background()),
                layoutOf(t), text));
    }

    /** Small JPEG of the template filled in with {@code text}, with any layout (editor) or the saved one. */
    public Optional<byte[]> preview(String institutionId, Optional<TemplateLayout> layout, DiplomaText text) {
        return find(institutionId).map(t -> DiplomaComposer.preview(composer.compose(
                DiplomaComposer.reduced(DiplomaComposer.readBackground(t.background())),
                layout.orElseGet(() -> layoutOf(t)), text)));
    }

    /** Small JPEG of the empty template, for the editor. */
    public Optional<byte[]> backgroundPreview(String institutionId) {
        return find(institutionId).map(t -> DiplomaComposer.preview(DiplomaComposer.readBackground(t.background())));
    }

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
}
