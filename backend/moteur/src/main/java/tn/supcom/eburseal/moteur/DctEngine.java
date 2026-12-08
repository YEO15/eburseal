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
 * The DCT 8x8 engine. Layers in place: the seal (task 3) and the watermark (task 2).
 *
 * <p>Still to come: fingerprint (task 4) and re-alignment (task 6). Until then
 * {@link #extract} reports no copy.
 *
 * <p>Stateless and thread-safe: the keys are fixed at construction, every call works on its
 * own copy of the page.
 */
public final class DctEngine implements DissimulationEngine {

    /** Length of the derived watermark key, in bytes. */
    private static final int WATERMARK_KEY = 32;

    /** Fingerprint of a copy: 64 bits, 16 lowercase hex characters (API contract v4). */
    private static final Pattern COPY_ID = Pattern.compile("[0-9a-f]{16}");

    private final PlatformKeys platformKeys;
    private final SealLayer seal;

    public DctEngine(PlatformKeys platformKeys, SecureRandom random) {
        this.platformKeys = Objects.requireNonNull(platformKeys, "platformKeys");
        this.seal = new SealLayer(platformKeys, Objects.requireNonNull(random, "random"));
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
        byte[] watermarkKey = keys.derive(InstitutionPurpose.WATERMARK, WATERMARK_KEY);
        try {
            int[] order = SealLayer.order(platformKeys, blocks);
            seal.write(blocks, order, diploma, nameCheck);
            WatermarkLayer.write(blocks, order, watermarkKey);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("seal cryptography unavailable", e);   // server fault, not the caller's
        } finally {
            Arrays.fill(watermarkKey, (byte) 0);
        }
        return new SealedDocument(blocks.toImage(), diploma.diplomaId(), copyId);
    }

    @Override
    public Extraction extract(DocumentImage photo, KeyLookup keys) throws InterruptedException {
        Objects.requireNonNull(photo, "photo");
        Objects.requireNonNull(keys, "keys");
        LumaBlocks blocks = LumaBlocks.of(photo);
        int[] order;
        Optional<SealCodec.Content> found;
        try {
            order = SealLayer.order(platformKeys, blocks);
            found = seal.read(blocks, order);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("seal cryptography unavailable", e);   // never hidden as "no seal"
        }
        if (found.isEmpty()) {
            return Extraction.unreadable();
        }
        // Until task 6, a decoded seal is what proves the blocks lined up.
        IssuedDiploma diploma = found.get().diploma();
        MarkReading name = NameZoneCheck.compare(photo, found.get().nameCheck());
        return new Extraction(true, Optional.of(diploma), watermark(blocks, order, keys, diploma), Optional.empty(), name);
    }

    /**
     * The watermark of the institution named in the seal. An unknown kid, or a kid of another
     * institution, gives UNREADABLE: the verdict is then decided by the signature check.
     */
    private static MarkReading watermark(LumaBlocks blocks, int[] order, KeyLookup keys, IssuedDiploma diploma) {
        Optional<VerificationKeys> found = keys.byKid(diploma.kid());
        if (found.isEmpty() || !found.get().institution().equals(diploma.institution())) {
            return MarkReading.UNREADABLE;
        }
        byte[] key = found.get().derive(InstitutionPurpose.WATERMARK, WATERMARK_KEY);
        try {
            return WatermarkLayer.read(blocks, order, key);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("watermark cryptography unavailable", e);
        } finally {
            Arrays.fill(key, (byte) 0);
        }
    }
}