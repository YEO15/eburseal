package tn.supcom.eburseal.upload;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.zip.CRC32;
import javax.imageio.ImageIO;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentNameDictionary;
import org.apache.pdfbox.pdmodel.PDEmbeddedFilesNameTreeNode;
import org.apache.pdfbox.pdmodel.PDJavascriptNameTreeNode;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.common.filespecification.PDComplexFileSpecification;
import org.apache.pdfbox.pdmodel.common.filespecification.PDEmbeddedFile;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAppearanceDictionary;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionGoTo;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionJavaScript;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionLaunch;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionURI;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageFitDestination;
import org.junit.jupiter.api.Test;

/** Task 12: every hostile or unexpected file is refused, for a stated reason. */
class UploadValidatorTest {

    private final UploadValidator validator = new UploadValidator();

    // ------------------------------------------------------------- fixtures

    private static byte[] image(String format, int w, int h) throws IOException {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, format, out);
        return out.toByteArray();
    }

    private interface PdfEdit {
        void apply(PDDocument doc, PDPage page) throws IOException;
    }

    private static byte[] pdf(PDRectangle size, PdfEdit edit) throws IOException {
        try (PDDocument doc = new PDDocument()) {
            PDPage page = new PDPage(size);
            doc.addPage(page);
            edit.apply(doc, page);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            doc.save(out);
            return out.toByteArray();
        }
    }

    private static byte[] a4(PdfEdit edit) throws IOException {
        return pdf(PDRectangle.A4, edit);
    }

    private static PDAnnotationLink link(org.apache.pdfbox.pdmodel.interactive.action.PDAction action) {
        PDAnnotationLink link = new PDAnnotationLink();
        link.setRectangle(new PDRectangle(10, 10, 100, 20));
        link.setAction(action);
        return link;
    }

    /** A real PNG header announcing w x h pixels, with almost no data: a decompression bomb. */
    private static byte[] pngClaiming(int w, int h) {
        ByteBuffer ihdr = ByteBuffer.allocate(13).putInt(w).putInt(h)
                .put((byte) 8).put((byte) 2).put((byte) 0).put((byte) 0).put((byte) 0);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes(new byte[] {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A});
        chunk(out, "IHDR", ihdr.array());
        chunk(out, "IDAT", new byte[] {0x78, (byte) 0x9C, 0x03, 0x00, 0x00, 0x00, 0x00, 0x01});
        chunk(out, "IEND", new byte[0]);
        return out.toByteArray();
    }

    private static void chunk(ByteArrayOutputStream out, String type, byte[] data) {
        byte[] t = type.getBytes(StandardCharsets.US_ASCII);
        out.writeBytes(ByteBuffer.allocate(4).putInt(data.length).array());
        out.writeBytes(t);
        out.writeBytes(data);
        CRC32 crc = new CRC32();
        crc.update(t);
        crc.update(data);
        out.writeBytes(ByteBuffer.allocate(4).putInt((int) crc.getValue()).array());
    }

    private RejectionReason rejected(byte[] content, UploadPurpose purpose) {
        return assertThrows(RejectedUploadException.class, () -> validator.validate(content, purpose)).reason();
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] out = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }

    // ------------------------------------------------------------- accepted

    @Test
    void acceptsAPngToIssueAndAJpegPhotoToVerify() throws Exception {
        var png = validator.validate(image("png", 1240, 1754), UploadPurpose.ISSUE);
        var jpeg = validator.validate(image("jpeg", 3000, 4000), UploadPurpose.VERIFY);
        assertEquals(1240, assertInstanceOf(ValidatedUpload.Image.class, png).pixels().getWidth());
        assertEquals(FileKind.JPEG, jpeg.kind());
    }

    @Test
    void acceptsAPlainOnePageA4PdfWithWebAndInternalLinks() throws Exception {
        byte[] content = a4((doc, page) -> {
            PDActionURI uri = new PDActionURI();
            uri.setURI("https://www.eburseal.me");
            PDActionGoTo goTo = new PDActionGoTo();
            PDPageFitDestination dest = new PDPageFitDestination();
            dest.setPage(page);
            goTo.setDestination(dest);
            page.getAnnotations().add(link(uri));
            page.getAnnotations().add(link(goTo));
        });
        var pdf = assertInstanceOf(ValidatedUpload.Pdf.class, validator.validate(content, UploadPurpose.ISSUE));
        assertEquals(PDRectangle.A4.getWidth(), pdf.widthPt(), 0.01);
        assertArrayEquals(content, pdf.content());
    }

    // ------------------------------------------------------------- size and format

    @Test
    void refusesEmptyAndOversizedFiles() {
        assertEquals(RejectionReason.EMPTY, rejected(new byte[0], UploadPurpose.VERIFY));
        assertEquals(RejectionReason.TOO_LARGE, rejected(new byte[UploadLimits.MAX_BYTES + 1], UploadPurpose.VERIFY));
    }

    @Test
    void refusesEveryOtherFormatWhateverItsName() throws Exception {
        byte[] svg = "<svg xmlns=\"http://www.w3.org/2000/svg\"><script>alert(1)</script></svg>"
                .getBytes(StandardCharsets.UTF_8);
        for (byte[] other : List.of(image("gif", 300, 300), image("bmp", 300, 300), svg,
                "GIF89a".getBytes(StandardCharsets.US_ASCII), "<?xml version=\"1.0\"?>".getBytes(StandardCharsets.US_ASCII))) {
            assertEquals(RejectionReason.UNKNOWN_FORMAT, rejected(other, UploadPurpose.VERIFY));
        }
    }

    @Test
    void refusesAFormatNotAllowedForThePurpose() throws Exception {
        assertEquals(RejectionReason.FORMAT_NOT_ALLOWED, rejected(image("jpeg", 800, 800), UploadPurpose.ISSUE));
    }

    // ------------------------------------------------------------- images

    @Test
    void refusesTooSmallImages() throws Exception {
        assertEquals(RejectionReason.IMAGE_TOO_SMALL, rejected(image("png", 100, 1000), UploadPurpose.VERIFY));
    }

    @Test
    void refusesADecompressionBombBeforeDecodingIt() {
        // 50 000 x 50 000 pixels announced in a file of about 70 bytes: refused from the header.
        byte[] bomb = pngClaiming(50_000, 50_000);
        assertEquals(RejectionReason.IMAGE_TOO_LARGE, rejected(bomb, UploadPurpose.VERIFY));
        // Each side under 10 000 but 81 million pixels in all.
        assertEquals(RejectionReason.IMAGE_TOO_LARGE, rejected(pngClaiming(9_000, 9_000), UploadPurpose.VERIFY));
    }

    @Test
    void refusesDataHiddenAfterTheEndOfAPng() throws Exception {
        byte[] hidden = concat(image("png", 800, 800), "<script>alert(1)</script>".getBytes(StandardCharsets.US_ASCII));
        assertEquals(RejectionReason.TRAILING_DATA, rejected(hidden, UploadPurpose.VERIFY));
    }

    @Test
    void refusesCorruptedImages() throws Exception {
        byte[] png = image("png", 800, 800);
        byte[] iend = Arrays.copyOfRange(png, png.length - 12, png.length);
        byte[] truncated = concat(Arrays.copyOf(png, 60), iend);
        assertEquals(RejectionReason.CORRUPTED, rejected(truncated, UploadPurpose.VERIFY));
        byte[] jpegHeaderOnly = Arrays.copyOf(image("jpeg", 800, 800), 20);
        assertEquals(RejectionReason.CORRUPTED, rejected(jpegHeaderOnly, UploadPurpose.VERIFY));
    }

    // ------------------------------------------------------------- PDF

    @Test
    void refusesPdfWithJavaScriptRunOnOpening() throws Exception {
        byte[] content = a4((doc, page) -> doc.getDocumentCatalog().setOpenAction(new PDActionJavaScript("app.alert(1)")));
        assertEquals(RejectionReason.PDF_ACTIVE_CONTENT, rejected(content, UploadPurpose.VERIFY));
    }

    @Test
    void refusesPdfWithDocumentLevelJavaScript() throws Exception {
        byte[] content = a4((doc, page) -> {
            PDJavascriptNameTreeNode js = new PDJavascriptNameTreeNode();
            js.setNames(java.util.Map.of("init", new PDActionJavaScript("app.alert(1)")));
            PDDocumentNameDictionary names = new PDDocumentNameDictionary(doc.getDocumentCatalog());
            names.setJavascript(js);
            doc.getDocumentCatalog().setNames(names);
        });
        assertEquals(RejectionReason.PDF_ACTIVE_CONTENT, rejected(content, UploadPurpose.VERIFY));
    }

    @Test
    void refusesPdfWithEmbeddedFiles() throws Exception {
        byte[] content = a4((doc, page) -> {
            PDEmbeddedFile file = new PDEmbeddedFile(doc, new ByteArrayInputStream("MZ".getBytes(StandardCharsets.US_ASCII)));
            PDComplexFileSpecification spec = new PDComplexFileSpecification();
            spec.setFile("invoice.exe");
            spec.setEmbeddedFile(file);
            PDEmbeddedFilesNameTreeNode tree = new PDEmbeddedFilesNameTreeNode();
            tree.setNames(java.util.Map.of("invoice.exe", spec));
            PDDocumentNameDictionary names = new PDDocumentNameDictionary(doc.getDocumentCatalog());
            names.setEmbeddedFiles(tree);
            doc.getDocumentCatalog().setNames(names);
        });
        assertEquals(RejectionReason.PDF_EMBEDDED_FILES, rejected(content, UploadPurpose.VERIFY));
    }

    @Test
    void refusesLinksThatLaunchProgramsOrChainAScript() throws Exception {
        byte[] launch = a4((doc, page) -> {
            PDActionLaunch action = new PDActionLaunch();
            action.setFile(new PDComplexFileSpecification());
            page.getAnnotations().add(link(action));
        });
        assertEquals(RejectionReason.PDF_ACTIVE_CONTENT, rejected(launch, UploadPurpose.VERIFY));
        byte[] chained = a4((doc, page) -> {
            PDActionURI uri = new PDActionURI();
            uri.setURI("https://www.eburseal.me");
            uri.setNext(List.of(new PDActionJavaScript("app.alert(1)")));   // a harmless link that runs a script next
            page.getAnnotations().add(link(uri));
        });
        assertEquals(RejectionReason.PDF_ACTIVE_CONTENT, rejected(chained, UploadPurpose.VERIFY));
    }

    @Test
    void refusesPdfWithXfaForm() throws Exception {
        byte[] content = a4((doc, page) -> {
            COSDictionary form = new COSDictionary();
            form.setString(COSName.XFA, "<xdp:xdp/>");
            doc.getDocumentCatalog().getCOSObject().setItem(COSName.ACRO_FORM, form);
        });
        assertEquals(RejectionReason.PDF_ACTIVE_CONTENT, rejected(content, UploadPurpose.VERIFY));
    }

    @Test
    void refusesEncryptedPdfEvenWithoutUserPassword() throws Exception {
        for (String userPassword : List.of("", "secret")) {
            byte[] content = a4((doc, page) -> {
                StandardProtectionPolicy policy = new StandardProtectionPolicy("owner", userPassword, new AccessPermission());
                policy.setEncryptionKeyLength(256);
                doc.protect(policy);
            });
            assertEquals(RejectionReason.PDF_ENCRYPTED, rejected(content, UploadPurpose.VERIFY));
        }
    }

    @Test
    void refusesPdfWithMoreThanOnePage() throws Exception {
        byte[] content = a4((doc, page) -> doc.addPage(new PDPage(PDRectangle.A4)));
        assertEquals(RejectionReason.PDF_PAGE_COUNT, rejected(content, UploadPurpose.VERIFY));
    }

    @Test
    void refusesPagesTooLargeOrTooSmallOnceRasterized() throws Exception {
        byte[] huge = pdf(new PDRectangle(14_400, 14_400), (doc, page) -> { });   // 200 x 200 in: 60 000 px
        byte[] tiny = pdf(new PDRectangle(50, 50), (doc, page) -> { });           // 208 px
        assertEquals(RejectionReason.PDF_PAGE_SIZE, rejected(huge, UploadPurpose.VERIFY));
        assertEquals(RejectionReason.PDF_PAGE_SIZE, rejected(tiny, UploadPurpose.VERIFY));
    }

    @Test
    void refusesDataAppendedAfterThePdfAndFakePdfs() throws Exception {
        byte[] appended = concat(a4((doc, page) -> { }), new byte[4096]);
        assertEquals(RejectionReason.TRAILING_DATA, rejected(appended, UploadPurpose.VERIFY));
        byte[] fake = "%PDF-1.7\nnot a pdf at all\n%%EOF".getBytes(StandardCharsets.US_ASCII);
        assertEquals(RejectionReason.CORRUPTED, rejected(fake, UploadPurpose.VERIFY));
    }

    // ------------------------------------------------------------- images drawn by a PDF page

    private static PDImageXObject gray(PDDocument doc, int w, int h) throws IOException {
        return LosslessFactory.createFromImage(doc, new BufferedImage(w, h, BufferedImage.TYPE_BYTE_GRAY));
    }

    @Test
    void refusesAValidPageDrawingAHugeImageBeforeRenderingIt() throws Exception {
        // 8 000 x 8 000 = 64 million pixels in a file of a few hundred KB: rendering it took ~1 GB.
        byte[] content = a4((doc, page) -> {
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.drawImage(gray(doc, 8000, 8000), 0, 0, 595, 842);
            }
        });
        long start = System.nanoTime();
        assertEquals(RejectionReason.PDF_IMAGE_TOO_LARGE, rejected(content, UploadPurpose.ISSUE));
        assertTrue((System.nanoTime() - start) / 1_000_000 < 2000, "refused without decoding the image");
    }

    @Test
    void addsUpImagesAndFollowsFormsAndAnnotationAppearances() throws Exception {
        // five 3 000 x 3 000 images: 45 million pixels in all
        byte[] many = a4((doc, page) -> {
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                for (int i = 0; i < 5; i++) {
                    cs.drawImage(gray(doc, 3000, 3000), 0, 0, 100, 100);
                }
            }
        });
        assertEquals(RejectionReason.PDF_IMAGE_TOO_LARGE, rejected(many, UploadPurpose.VERIFY));
        // the huge image hidden inside a form XObject
        byte[] inForm = a4((doc, page) -> {
            PDAppearanceStream form = new PDAppearanceStream(doc);   // a form XObject
            form.setBBox(PDRectangle.A4);
            form.setResources(new PDResources());
            try (PDPageContentStream cs = new PDPageContentStream(doc, form)) {
                cs.drawImage(gray(doc, 8000, 8000), 0, 0, 595, 842);
            }
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.drawForm(form);
            }
        });
        assertEquals(RejectionReason.PDF_IMAGE_TOO_LARGE, rejected(inForm, UploadPurpose.VERIFY));
        // ... or inside the appearance of an annotation (also rendered)
        byte[] inAnnotation = a4((doc, page) -> {
            PDAppearanceStream appearance = new PDAppearanceStream(doc);
            appearance.setBBox(new PDRectangle(100, 100));
            appearance.setResources(new PDResources());
            try (PDPageContentStream cs = new PDPageContentStream(doc, appearance)) {
                cs.drawImage(gray(doc, 8000, 8000), 0, 0, 100, 100);
            }
            PDAnnotationLink annot = new PDAnnotationLink();
            annot.setRectangle(new PDRectangle(10, 10, 100, 100));
            PDAppearanceDictionary ap = new PDAppearanceDictionary();
            ap.setNormalAppearance(appearance);
            annot.setAppearance(ap);
            page.getAnnotations().add(annot);
        });
        assertEquals(RejectionReason.PDF_IMAGE_TOO_LARGE, rejected(inAnnotation, UploadPurpose.VERIFY));
    }

    @Test
    void refusesAHugeInlineImage() throws Exception {
        byte[] content = a4((doc, page) -> {
            String ops = "q 100 0 0 100 0 0 cm\nBI /W 20000 /H 20000 /BPC 1 /CS /G ID \u0000\u0000 EI\nQ\n";
            page.setContents(new PDStream(doc, new ByteArrayInputStream(ops.getBytes(StandardCharsets.ISO_8859_1))));
        });
        assertEquals(RejectionReason.PDF_IMAGE_TOO_LARGE, rejected(content, UploadPurpose.VERIFY));
    }

    @Test
    void acceptsAnOrdinaryPhotoOnTheDiplomaAndMeasuresTheVisiblePage() throws Exception {
        byte[] photo = a4((doc, page) -> {
            try (PDPageContentStream cs = new PDPageContentStream(doc, page)) {
                cs.drawImage(gray(doc, 600, 800), 40, 600, 120, 160);
            }
        });
        assertInstanceOf(ValidatedUpload.Pdf.class, validator.validate(photo, UploadPurpose.ISSUE));
        // A huge MediaBox but an A4 CropBox: only the A4 part is rendered, so it is accepted.
        byte[] cropped = pdf(new PDRectangle(14_400, 14_400), (doc, page) -> page.setCropBox(PDRectangle.A4));
        var pdf = assertInstanceOf(ValidatedUpload.Pdf.class, validator.validate(cropped, UploadPurpose.VERIFY));
        assertEquals(PDRectangle.A4.getWidth(), pdf.widthPt(), 0.01);
    }

    @Test
    void flattensTransparencyOntoWhite() throws Exception {
        BufferedImage transparent = new BufferedImage(400, 400, BufferedImage.TYPE_INT_ARGB);   // all 0x00000000
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(transparent, "png", out);
        var image = assertInstanceOf(ValidatedUpload.Image.class, validator.validate(out.toByteArray(), UploadPurpose.ISSUE));
        assertEquals(0xFFFFFF, image.pixels().getRGB(10, 10) & 0xFFFFFF);
        assertEquals(false, image.pixels().getColorModel().hasAlpha());
    }

    // ------------------------------------------------------------- request body

    @Test
    void readsABoundedBodyAndStopsBeyondTheLimit() throws Exception {
        assertEquals(3, UploadValidator.readBounded(new ByteArrayInputStream(new byte[3]), 3).length);
        assertEquals(RejectionReason.TOO_LARGE, assertThrows(RejectedUploadException.class,
                () -> UploadValidator.readBounded(new ByteArrayInputStream(new byte[4]), 3)).reason());
        assertEquals(RejectionReason.EMPTY, assertThrows(RejectedUploadException.class,
                () -> UploadValidator.readBounded(new ByteArrayInputStream(new byte[0]), 3)).reason());
    }
}
