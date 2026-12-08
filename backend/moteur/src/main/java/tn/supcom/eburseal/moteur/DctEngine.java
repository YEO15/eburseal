package tn.supcom.eburseal.moteur;

import tn.supcom.eburseal.commun.IssuedDiploma;
import tn.supcom.eburseal.commun.keys.InstitutionKeys;
import tn.supcom.eburseal.commun.keys.InstitutionPurpose;
import tn.supcom.eburseal.commun.keys.KeyLookup;
import tn.supcom.eburseal.commun.keys.PlatformKeys;
import tn.supcom.eburseal.commun.keys.VerificationKeys;

import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * The DCT 8x8 engine. Layers, in the same secret order of blocks and never sharing one:
 * the seal (task 3), the watermark (task 2) and the fingerprint of the copy (task 4).
 *
 * <p>Re-alignment (task 6, first version): a page read at another size is brought back to the
 * size of issued pages ({@link Realignment}); a cut, rotated or tilted page stays UNDETERMINED.
 *
 * <p>Stateless and thread-safe: the keys are fixed at construction, every call works on its
 * own copy of the page.
 */
public final class DctEngine implements DissimulationEngine {

    /** Length of the derived watermark and fingerprint keys, in bytes. */
    private static final int MARK_KEY = 32;

    /** Fingerprint of a copy: 64 bits, 16 lowercase hex characters (API contract v4). */
    private static final Pattern COPY_ID = Pattern.compile("[0-9a-f]{16}");

    private final PlatformKeys platformKeys;
    private final SealLayer seal;
    /** Long side of the issued pages, where a resized picture is brought back (task 6). */
    private final int pageLongSide;

    public DctEngine(PlatformKeys platformKeys, SecureRandom random) {
        this(platformKeys, random, Realignment.A4_LONG_SIDE);
    }

    /** For the tests, whose pages are smaller than an A4 page at 300 dpi. */
    DctEngine(PlatformKeys platformKeys, SecureRandom random, int pageLongSide) {
        this.platformKeys = Objects.requireNonNull(platformKeys, "platformKeys");
        this.seal = new SealLayer(platformKeys, Objects.requireNonNull(random, "random"));
        this.pageLongSide = pageLongSide;
    }

    @Override
    public SealedDocument seal(DocumentImage page, IssuedDiploma diploma, String copyId,
                               InstitutionKeys keys, NameZone nameZone) throws InterruptedException {
        Objects.requireNonNull(page, "page");
        Objects.requireNonNull(diploma, "diploma");
        Objects.requireNonNull(keys, "keys");
        Objects.requireNonNull(nameZone, "nameZone");
        if (copyId == null || !COPY_ID.matcher(copyId).matches()) {
            throw new IllegalArgumentException("copyId must be 16 lowercase hex characters");
        }
        if (!diploma.institution().equals(keys.institution()) || !diploma.kid().equals(keys.kid())) {
            throw new IllegalArgumentException("the diploma does not belong to these keys");
        }
        byte[] nameCheck = NameZoneCheck.measure(page, nameZone);      // on the page as composed
        LumaBlocks blocks = LumaBlocks.of(page);
        byte[] watermarkKey = keys.derive(InstitutionPurpose.WATERMARK, MARK_KEY);
        byte[] fingerprintKey = keys.derive(InstitutionPurpose.FINGERPRINT, MARK_KEY);
        try {
            int[] order = SealLayer.order(platformKeys, blocks);
            seal.write(blocks, order, diploma, nameCheck);
            WatermarkLayer.write(blocks, order, watermarkKey);
            FingerprintLayer.write(blocks, order, fingerprintKey, copyId);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("seal cryptography unavailable", e);   // server fault, not the caller's
        } finally {
            Arrays.fill(watermarkKey, (byte) 0);
            Arrays.fill(fingerprintKey, (byte) 0);
        }
        return new SealedDocument(blocks.toImage(), diploma.diplomaId(), copyId);
    }

    @Override
    public Extraction extract(DocumentImage photo, KeyLookup keys) throws InterruptedException {
        Objects.requireNonNull(photo, "photo");
        Objects.requireNonNull(keys, "keys");
        // Task 6: the picture as it is first, then brought back to the size of issued pages.
        // A decoded seal (Reed-Solomon, then AES-GCM) is what proves the blocks lined up.
        Aligned page = read(photo);
        if (page == null) {
            for (DocumentImage candidate : Realignment.candidates(photo, pageLongSide)) {
                page = read(candidate);
                if (page != null) {
                    break;
                }
            }
        }
        if (page == null) {
            return Extraction.unreadable();
        }
        LumaBlocks blocks = page.blocks();
        int[] order = page.order();
        IssuedDiploma diploma = page.content().diploma();
        MarkReading name = NameZoneCheck.compare(page.image(), page.content().nameCheck());
        Optional<VerificationKeys> institution = keys.byKid(diploma.kid())
                .filter(k -> k.institution().equals(diploma.institution()));
        if (institution.isEmpty()) {
            // Unknown kid, or a kid of another institution: no key to judge the marks with.
            // UNREADABLE, never PRESENT: the verdict is then decided by the signature check.
            return new Extraction(true, Optional.of(diploma), MarkReading.UNREADABLE, Optional.empty(), name);
        }
        byte[] watermarkKey = institution.get().derive(InstitutionPurpose.WATERMARK, MARK_KEY);
        byte[] fingerprintKey = institution.get().derive(InstitutionPurpose.FINGERPRINT, MARK_KEY);
        try {
            return new Extraction(true, Optional.of(diploma), WatermarkLayer.read(blocks, order, watermarkKey),
                    FingerprintLayer.read(blocks, order, fingerprintKey), name);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("mark cryptography unavailable", e);
        } finally {
            Arrays.fill(watermarkKey, (byte) 0);
            Arrays.fill(fingerprintKey, (byte) 0);
        }
    }

    /** A picture whose seal was read: the blocks, their order and the content of the seal. */
    private record Aligned(DocumentImage image, LumaBlocks blocks, int[] order, SealCodec.Content content) {
    }

    /** The seal of {@code image} read as it is, or null if there is none at this size. */
    private Aligned read(DocumentImage image) throws InterruptedException {
        LumaBlocks blocks = LumaBlocks.of(image);
        try {
            int[] order = SealLayer.order(platformKeys, blocks);
            Optional<SealCodec.Content> found = seal.read(blocks, order);
            return found.map(content -> new Aligned(image, blocks, order, content)).orElse(null);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("seal cryptography unavailable", e);   // never hidden as "no seal"
        }
    }
}
