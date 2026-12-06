package tn.supcom.eburseal.moteur;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tn.supcom.eburseal.commun.IssuedDiploma;
import tn.supcom.eburseal.commun.keys.InstitutionKeys;
import tn.supcom.eburseal.commun.keys.KeyLookup;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.awt.image.ConvolveOp;
import java.awt.image.Kernel;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Random;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Task 8: quality bench of the engine, on diploma pages as the platform makes them (template of
 * an institution drawn at 300 dpi, then filled), not on a synthetic square.
 *
 * <p>For each page: the seal is hidden, its invisibility measured (PSNR), then the page goes
 * through the transformations a diploma meets in real life, and the seal is read back.
 * <ul>
 *   <li>REQUIRED (asserted, the build fails otherwise): PSNR at least 40 dB (SR-DIM-04); seal read
 *       on every page after JPEG 95 (the stored PDF), JPEG 75, JPEG 95 then 75 (a phone saving
 *       the PDF picture again), and a 75 % resize after JPEG 95 then 75.</li>
 *   <li>MEASURED (reported, not asserted): harder cases, to follow the progress of the engine;
 *       rotation and cropping need the re-alignment of task 6.</li>
 * </ul>
 * The report is written to {@code target/bench/seal-bench.md}. Run:
 * {@code mvn -pl moteur -am test -Dgroups=bench -Dsurefire.excludedGroups=none}
 */
@Tag("bench")
class SealBenchTest {

    private static final int PAGES = Integer.getInteger("bench.pages", 6);
    private static final String COPY = "9f86d081884c7d65";
    private static final KeyLookup NO_KEYS = kid -> Optional.empty();

    private record Attack(String name, boolean required, UnaryOperator<DocumentImage> apply) {
    }

    private static final List<Attack> ATTACKS = List.of(
            new Attack("JPEG 95 (PDF stocké)", true, p -> jpeg(p, 0.95f)),
            new Attack("JPEG 75", true, p -> jpeg(p, 0.75f)),
            new Attack("JPEG 95 puis 75", true, p -> jpeg(jpeg(p, 0.95f), 0.75f)),
            new Attack("JPEG 95 puis 75, réduit à 75 %", true, p -> resized(jpeg(jpeg(p, 0.95f), 0.75f), 0.75)),
            new Attack("JPEG 60", false, p -> jpeg(p, 0.60f)),
            new Attack("JPEG 50", false, p -> jpeg(p, 0.50f)),
            new Attack("Réduit à 50 %, JPEG 85", false, p -> resized(jpeg(p, 0.85f), 0.50)),
            new Attack("Flou léger + bruit + luminosité (impression, scan)", false, SealBenchTest::printScan),
            new Attack("Rotation de 1° (attend la tâche 6)", false, p -> rotated(p, 1.0)),
            new Attack("Recadrage de 2 % (attend la tâche 6)", false, p -> cropped(p, 0.02)));

    @Test
    void sealBench() throws Exception {
        DctEngine engine = new DctEngine(SealLayerTest.keys(7), new SecureRandom());
        DocumentImage template = template();
        int[] read = new int[ATTACKS.size()];
        int[] named = new int[ATTACKS.size()];
        int renamedSeen = 0;
        int markedForged = 0;
        int markedPresent = 0;
        long[] millis = new long[ATTACKS.size()];
        double minDb = Double.POSITIVE_INFINITY;
        double sumDb = 0;
        long sealMillis = 0;

        for (int i = 0; i < PAGES; i++) {
            DocumentImage page = filled(template, i);
            IssuedDiploma diploma = diploma(i);
            InstitutionKeys keys = DctEngineTest.institution(diploma.institution(), diploma.kid());
            long start = System.nanoTime();
            DocumentImage sealed = engine.seal(page, diploma, COPY, keys, nameZone(page)).image();
            sealMillis += (System.nanoTime() - start) / 1_000_000;
            double db = Psnr.of(page, sealed);
            minDb = Math.min(minDb, db);
            sumDb += db;
            for (int a = 0; a < ATTACKS.size(); a++) {
                DocumentImage attacked = ATTACKS.get(a).apply().apply(sealed);
                long t = System.nanoTime();
                Extraction extraction = engine.extract(attacked, NO_KEYS);
                millis[a] += (System.nanoTime() - t) / 1_000_000;
                if (extraction.seal().equals(Optional.of(diploma))) {
                    read[a]++;
                    if (extraction.nameZone() == MarkReading.PRESENT) {
                        named[a]++;
                    }
                }
            }
            // A forger keeps the real page and prints another graduate's name in its place.
            DocumentImage forged = jpeg(jpeg(renamed(template, sealed, NAMES[(i + 3) % NAMES.length]), 0.95f), 0.75f);
            Extraction caught = engine.extract(forged, NO_KEYS);
            if (caught.seal().isPresent() && caught.nameZone() == MarkReading.ABSENT) {
                renamedSeen++;
            }
            // An honest holder's diploma with a stain, a stroke or a stamp across the name.
            for (int m = 0; m < 3; m++) {
                MarkReading marked = engine.extract(jpeg(jpeg(marked(sealed, m), 0.95f), 0.75f), NO_KEYS).nameZone();
                markedForged += marked == MarkReading.ABSENT ? 1 : 0;
                markedPresent += marked == MarkReading.PRESENT ? 1 : 0;
            }
        }

        String report = report(template, minDb, sumDb / PAGES, sealMillis / PAGES, read, named, millis, renamedSeen)
                + String.format(Locale.FRANCE, "Tache, trait de stylo ou tampon sur le vrai nom (%d cas) : "
                + "falsifié %d (exigé : 0), nom reconnu %d, indéterminé %d.%n", 3 * PAGES, markedForged, markedPresent,
                3 * PAGES - markedForged - markedPresent);
        Path out = Path.of("target", "bench", "seal-bench.md");
        Files.createDirectories(out.getParent());
        Files.writeString(out, report, StandardCharsets.UTF_8);
        System.out.println(report);

        assertTrue(minDb >= Psnr.MIN_INVISIBLE_DB, "PSNR " + minDb + " dB");
        for (int a = 0; a < ATTACKS.size(); a++) {
            if (ATTACKS.get(a).required()) {
                assertTrue(read[a] == PAGES, ATTACKS.get(a).name() + " : " + read[a] + " / " + PAGES);
                assertTrue(named[a] == PAGES, ATTACKS.get(a).name() + ", nom : " + named[a] + " / " + PAGES);
            }
        }
        assertTrue(renamedSeen == PAGES, "nom remplacé détecté : " + renamedSeen + " / " + PAGES);
        assertTrue(markedForged == 0, "tache ou trait sur un vrai nom donné falsifié : " + markedForged);
    }

    // ------------------------------------------------------------------ pages

    /** The institution template of the CI fixtures, drawn at 300 dpi as the platform does. */
    private static DocumentImage template() throws IOException, InterruptedException {
        try (InputStream in = SealBenchTest.class.getResourceAsStream("/bench/diploma-template.pdf")) {
            return PdfRasterizer.firstPage(in.readAllBytes());
        }
    }

    private static final String[] NAMES = {"KONÉ Aminata Grâce", "N'GUESSAN Kouadio Ange-Emmanuel", "TRAORÉ Ibrahim",
            "YAO Akissi Marie-Laure", "OUATTARA Souleymane", "BAMBA Fatoumata", "KOUASSI Jean-Baptiste Désiré",
            "DIALLO Mariam"};
    private static final String[] TITLES = {"Master Cybersécurité et Intelligence Artificielle", "Licence en Informatique",
            "Diplôme d'Ingénieur en Télécommunications", "Master Réseaux et Systèmes"};

    /** The template filled like a real diploma: a different name, title and date on each page. */
    private static DocumentImage filled(DocumentImage template, int i) {
        BufferedImage source = template.pixels();
        BufferedImage page = new BufferedImage(source.getWidth(), source.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = page.createGraphics();
        g.drawImage(source, 0, 0, null);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        int w = page.getWidth();
        int h = page.getHeight();
        g.setColor(new Color(20, 24, 34));
        center(g, new Font(Font.SERIF, Font.BOLD, w / 32), NAMES[i % NAMES.length], w, (int) (h * 0.50));
        center(g, new Font(Font.SERIF, Font.PLAIN, w / 42), TITLES[i % TITLES.length], w, (int) (h * 0.41));
        center(g, new Font(Font.SERIF, Font.ITALIC, w / 56), "Mention Très bien", w, (int) (h * 0.57));
        center(g, new Font(Font.SERIF, Font.PLAIN, w / 60), "Délivré le " + (1 + i) + " juillet 2026", w, (int) (h * 0.66));
        g.fillRect(w - w / 7, h - w / 7, w / 10, w / 10);      // where the QR code goes
        g.dispose();
        return new DocumentImage(page);
    }

    /** The line where {@link #filled} prints the name: its whole allowed width, ascent to descent. */
    static NameZone nameZone(DocumentImage page) {
        double width = page.pixels().getWidth();
        double height = page.pixels().getHeight();
        double size = width / 32;
        double top = (height * 0.50 - size) / height;
        double bottom = (height * 0.50 + size * 0.35) / height;
        return new NameZone(0.08, top, 0.84, bottom - top);
    }

    /** A stain (0), a pen stroke (1) or a round stamp (2) across the name of an honest holder. */
    private static DocumentImage marked(DocumentImage sealed, int kind) {
        BufferedImage page = sealed.pixels();
        BufferedImage out = new BufferedImage(page.getWidth(), page.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.drawImage(page, 0, 0, null);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        int w = page.getWidth();
        int y = (int) (page.getHeight() * 0.50);
        switch (kind) {
            case 0 -> {
                g.setColor(new Color(150, 110, 60, 70));
                g.fillOval(w * 2 / 5, y - w / 25, w / 6, w / 14);
            }
            case 1 -> {
                g.setColor(new Color(30, 50, 160));
                g.setStroke(new java.awt.BasicStroke(w / 900f));
                g.drawLine(w / 4, y + w / 120, w * 3 / 5, y - w / 50);
            }
            default -> {
                g.setColor(new Color(190, 30, 40, 120));
                g.setStroke(new java.awt.BasicStroke(w / 500f));
                g.drawOval(w * 3 / 5, y - w / 16, w / 10, w / 10);
            }
        }
        g.dispose();
        return new DocumentImage(out);
    }

    /** The sealed page with the name line wiped back to the template and another name printed. */
    static DocumentImage renamed(DocumentImage template, DocumentImage sealed, String name) {
        BufferedImage page = sealed.pixels();
        BufferedImage out = new BufferedImage(page.getWidth(), page.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.drawImage(page, 0, 0, null);
        int[] zone = nameZone(sealed).pixels(page.getWidth(), page.getHeight());
        g.drawImage(template.pixels().getSubimage(zone[0], zone[1], zone[2], zone[3]), zone[0], zone[1], null);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(new Color(20, 24, 34));
        center(g, new Font(Font.SERIF, Font.BOLD, page.getWidth() / 32), name, page.getWidth(), (int) (page.getHeight() * 0.50));
        g.dispose();
        return new DocumentImage(out);
    }

    private static void center(Graphics2D g, Font font, String text, int width, int y) {
        g.setFont(font);
        int x = (width - g.getFontMetrics().stringWidth(text)) / 2;
        g.drawString(text, x, y);
    }

    private static IssuedDiploma diploma(int i) {
        IssuedDiploma base = SealLayerTest.DIPLOMA;
        String id = String.format(Locale.ROOT, "3f2a9c1e-5b7d-4e8a-9c21-%012x", 0x7d4e5f6a8b90L + i);
        return new IssuedDiploma(id, base.institution(), base.holderRef(), TITLES[i % TITLES.length]
                .replace("é", "e").replace("'", " "), 2026, base.kid(), base.signature());
    }

    // ------------------------------------------------------------------ attacks

    static DocumentImage jpeg(DocumentImage page, float quality) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(quality);
            try (MemoryCacheImageOutputStream out = new MemoryCacheImageOutputStream(bytes)) {
                writer.setOutput(out);
                writer.write(null, new IIOImage(page.pixels(), null, null), param);
            } finally {
                writer.dispose();
            }
            return new DocumentImage(ImageIO.read(new ByteArrayInputStream(bytes.toByteArray())));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Shrunk, then brought back to its size (the re-alignment of task 6 will do this in real use). */
    static DocumentImage resized(DocumentImage page, double scale) {
        BufferedImage p = page.pixels();
        BufferedImage small = draw(p, (int) (p.getWidth() * scale), (int) (p.getHeight() * scale), null);
        return new DocumentImage(draw(small, p.getWidth(), p.getHeight(), null));
    }

    private static DocumentImage printScan(DocumentImage page) {
        BufferedImage p = page.pixels();
        float[] blur = {1 / 16f, 2 / 16f, 1 / 16f, 2 / 16f, 4 / 16f, 2 / 16f, 1 / 16f, 2 / 16f, 1 / 16f};
        BufferedImage soft = new ConvolveOp(new Kernel(3, 3, blur), ConvolveOp.EDGE_NO_OP, null).filter(p, null);
        Random random = new Random(42);
        for (int y = 0; y < soft.getHeight(); y++) {
            for (int x = 0; x < soft.getWidth(); x++) {
                int rgb = soft.getRGB(x, y);
                int noise = (int) Math.round(random.nextGaussian() * 2.0) - 4;      // grain, slightly darker
                int r = clamp(((rgb >> 16) & 0xFF) + noise);
                int gr = clamp(((rgb >> 8) & 0xFF) + noise);
                int b = clamp((rgb & 0xFF) + noise);
                soft.setRGB(x, y, (r << 16) | (gr << 8) | b);
            }
        }
        return jpeg(new DocumentImage(soft), 0.85f);
    }

    private static DocumentImage rotated(DocumentImage page, double degrees) {
        BufferedImage p = page.pixels();
        AffineTransform turn = AffineTransform.getRotateInstance(Math.toRadians(degrees), p.getWidth() / 2.0, p.getHeight() / 2.0);
        return new DocumentImage(draw(p, p.getWidth(), p.getHeight(), turn));
    }

    private static DocumentImage cropped(DocumentImage page, double margin) {
        BufferedImage p = page.pixels();
        int dx = (int) (p.getWidth() * margin);
        int dy = (int) (p.getHeight() * margin);
        BufferedImage inner = p.getSubimage(dx, dy, p.getWidth() - 2 * dx, p.getHeight() - 2 * dy);
        return new DocumentImage(draw(inner, inner.getWidth(), inner.getHeight(), null));
    }

    private static BufferedImage draw(BufferedImage source, int width, int height, AffineTransform transform) {
        BufferedImage out = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, width, height);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        if (transform != null) {
            g.drawImage(source, transform, null);
        } else {
            g.drawImage(source, 0, 0, width, height, null);
        }
        g.dispose();
        return out;
    }

    private static int clamp(int v) {
        return Math.max(0, Math.min(255, v));
    }

    // ------------------------------------------------------------------ report

    private static String mark(int count) {
        return count == PAGES ? "✅" : count == 0 ? "❌" : "⚠️";
    }

    private static String report(DocumentImage template, double minDb, double meanDb, long sealMillis,
                                 int[] read, int[] named, long[] millis, int renamedSeen) {
        StringBuilder r = new StringBuilder();
        r.append("# Banc de qualité du sceau (tâche 8)\n\n");
        r.append(String.format(Locale.FRANCE, "Pages : %d diplômes remplis sur le modèle de test, %d x %d pixels (300 dpi).%n%n",
                PAGES, template.pixels().getWidth(), template.pixels().getHeight()));
        r.append(String.format(Locale.FRANCE, "Invisibilité (SR-DIM-04, seuil 40 dB) : PSNR minimal %.1f dB, moyen %.1f dB. "
                + "Scellement : %d ms par page.%n%n", minDb, meanDb, sealMillis));
        int blocks = (template.pixels().getWidth() / 8) * (template.pixels().getHeight() / 8);
        // An A4 page at d dpi has (11.69 d / 8) x (8.27 d / 8) blocks: the lowest d that holds the seal.
        double minDpi = Math.sqrt(SealLayer.RESERVED_BLOCKS / (11.69 * 8.27 / 64));
        r.append(String.format(Locale.FRANCE, "Place : %d blocs sur la page, %d réservés au sceau (%.0f %%). "
                + "Une page A4 doit faire au moins %.0f dpi pour le recevoir, sans compter le filigrane et l'empreinte.%n%n",
                blocks, SealLayer.RESERVED_BLOCKS, 100.0 * SealLayer.RESERVED_BLOCKS / blocks, Math.ceil(minDpi)));
        r.append("| Transformation | Exigée | Sceau relu | Nom reconnu | Lecture (ms par page) |\n|---|---|---|---|---|\n");
        for (int a = 0; a < ATTACKS.size(); a++) {
            Attack attack = ATTACKS.get(a);
            r.append(String.format(Locale.FRANCE, "| %s | %s | %d / %d %s | %d / %d %s | %d |%n", attack.name(),
                    attack.required() ? "oui" : "non", read[a], PAGES, mark(read[a]), named[a], PAGES, mark(named[a]),
                    millis[a] / PAGES));
        }
        r.append(String.format(Locale.FRANCE, "%nNom remplacé par celui d'un autre diplômé (puis JPEG 95 et 75) : "
                + "détecté %d / %d %s (exigé).%n", renamedSeen, PAGES, mark(renamedSeen)));
        r.append("\nLigne « Exigée » : le build échoue si une seule page n'est pas relue.\n");
        return r.toString();
    }
}
