package tn.supcom.eburseal.moteur;

import org.junit.jupiter.api.Test;
import tn.supcom.eburseal.commun.IssuedDiploma;
import tn.supcom.eburseal.commun.keys.InstitutionKeys;
import tn.supcom.eburseal.commun.keys.InstitutionPurpose;
import tn.supcom.eburseal.commun.keys.KeyLookup;
import tn.supcom.eburseal.commun.keys.KeyStatus;
import tn.supcom.eburseal.commun.keys.VerificationKeys;

import java.awt.image.BufferedImage;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DctEngineTest {

    static final IssuedDiploma DIPLOMA = SealLayerTest.DIPLOMA;
    static final String COPY = "9f86d081884c7d65";
    static final KeyLookup NO_KEYS = kid -> Optional.empty();

    static InstitutionKeys institution(String name, String kid) {
        return new InstitutionKeys() {
            public String institution() { return name; }
            public String kid() { return kid; }
            public byte[] sign(byte[] message) { throw new UnsupportedOperationException(); }
            public byte[] derive(InstitutionPurpose purpose, int length) { return new byte[length]; }
        };
    }

    static final InstitutionKeys SUPCOM = institution(DIPLOMA.institution(), DIPLOMA.kid());

    /** Verification keys of {@code institution}; {@code seed} fixes its derived keys (0: those of SUPCOM). */
    static KeyLookup lookup(String institution, int seed) {
        VerificationKeys keys = new VerificationKeys() {
            public String institution() { return institution; }
            public String kid() { return DIPLOMA.kid(); }
            public KeyStatus status() { return KeyStatus.ACTIVE; }
            public PublicKey publicKey() { throw new UnsupportedOperationException(); }
            public byte[] derive(InstitutionPurpose purpose, int length) {
                byte[] key = new byte[length];
                Arrays.fill(key, (byte) seed);
                return key;
            }
        };
        return kid -> kid.equals(DIPLOMA.kid()) ? Optional.of(keys) : Optional.empty();
    }

    static final KeyLookup SUPCOM_KEYS = lookup(DIPLOMA.institution(), 0);

    private final DctEngine engine = new DctEngine(SealLayerTest.keys(1), new SecureRandom());

    @Test
    void theSealIsReadBackByTheEngine() throws Exception {
        SealedDocument sealed = engine.seal(SealLayerTest.page(), DIPLOMA, COPY, SUPCOM, NameZoneCheckTest.ZONE);
        assertEquals(DIPLOMA.diplomaId(), sealed.diplomaId());
        assertEquals(COPY, sealed.copyId());
        Extraction read = engine.extract(sealed.image(), NO_KEYS);
        assertTrue(read.aligned());
        assertEquals(Optional.of(DIPLOMA), read.seal());
    }

    /** Task 2: the watermark of the institution named in the seal is found, even after JPEG 75. */
    @Test
    void theWatermarkOfTheInstitutionIsPresent() throws Exception {
        SealedDocument sealed = engine.seal(SealLayerTest.page(), DIPLOMA, COPY, SUPCOM, NameZoneCheckTest.ZONE);
        assertEquals(MarkReading.PRESENT, engine.extract(sealed.image(), SUPCOM_KEYS).watermark());
        assertEquals(MarkReading.PRESENT, engine.extract(SealBenchTest.jpeg(sealed.image(), 0.75f), SUPCOM_KEYS).watermark());
    }

    /** Task 4: the copy id given at sealing is read back with the institution's keys, after JPEG 75 too. */
    @Test
    void theCopyIdIsReadBack() throws Exception {
        SealedDocument sealed = engine.seal(SealLayerTest.page(), DIPLOMA, COPY, SUPCOM, NameZoneCheckTest.ZONE);
        assertEquals(Optional.of(COPY), engine.extract(sealed.image(), SUPCOM_KEYS).copyId());
        assertEquals(Optional.of(COPY), engine.extract(SealBenchTest.jpeg(sealed.image(), 0.75f), SUPCOM_KEYS).copyId());
        assertEquals(Optional.empty(), engine.extract(sealed.image(), NO_KEYS).copyId());     // no key, no copy
    }

    /** Same kid, other secret: the pattern is not there, ABSENT (the verdict says FORGED). */
    @Test
    void anotherWatermarkKeyGivesAbsent() throws Exception {
        SealedDocument sealed = engine.seal(SealLayerTest.page(), DIPLOMA, COPY, SUPCOM, NameZoneCheckTest.ZONE);
        assertEquals(MarkReading.ABSENT, engine.extract(sealed.image(), lookup(DIPLOMA.institution(), 9)).watermark());
    }

    /** Unknown kid, or a kid of another institution: no key to judge with, never PRESENT. */
    @Test
    void withoutTheInstitutionsKeyTheWatermarkIsUnreadable() throws Exception {
        SealedDocument sealed = engine.seal(SealLayerTest.page(), DIPLOMA, COPY, SUPCOM, NameZoneCheckTest.ZONE);
        assertEquals(MarkReading.UNREADABLE, engine.extract(sealed.image(), NO_KEYS).watermark());
        assertEquals(MarkReading.UNREADABLE, engine.extract(sealed.image(), lookup("esatic", 0)).watermark());
    }

    /** The caller's page is never modified: the engine works on a copy. */
    @Test
    void thePageGivenIsNotModified() throws Exception {
        DocumentImage page = SealLayerTest.page();
        int before = page.pixels().getRGB(100, 100);
        SealedDocument sealed = engine.seal(page, DIPLOMA, COPY, SUPCOM, NameZoneCheckTest.ZONE);
        assertNotSame(page.pixels(), sealed.image().pixels());
        assertEquals(before, page.pixels().getRGB(100, 100));
    }

    @Test
    void aPhotoWithoutSealIsUnreadable() throws Exception {
        assertEquals(Extraction.unreadable(), engine.extract(SealLayerTest.page(), NO_KEYS));
        DocumentImage tooSmall = new DocumentImage(new BufferedImage(600, 600, BufferedImage.TYPE_INT_RGB));
        assertFalse(engine.extract(tooSmall, NO_KEYS).aligned());
    }

    /** An issuer can only seal diplomas of its own institution and its own current key. */
    @Test
    void refusesADiplomaOfAnotherInstitutionOrKey() {
        assertThrows(IllegalArgumentException.class,
                () -> engine.seal(SealLayerTest.page(), DIPLOMA, COPY, institution("esatic", DIPLOMA.kid()), NameZoneCheckTest.ZONE));
        assertThrows(IllegalArgumentException.class,
                () -> engine.seal(SealLayerTest.page(), DIPLOMA, COPY, institution(DIPLOMA.institution(), "supcom-old"), NameZoneCheckTest.ZONE));
    }

    /** A real diploma reads its name zone back; the same page with another name gives ABSENT. */
    @Test
    void aReplacedNameIsSeenByTheEngine() throws Exception {
        SealedDocument sealed = engine.seal(SealLayerTest.page(), DIPLOMA, COPY, SUPCOM, NameZoneCheckTest.ZONE);
        assertEquals(MarkReading.PRESENT, engine.extract(SealBenchTest.jpeg(sealed.image(), 0.75f), NO_KEYS).nameZone());
        DocumentImage forged = NameZoneCheckTest.renamed(sealed.image(), "DIPLOME D'ARCHITECTE");
        Extraction read = engine.extract(SealBenchTest.jpeg(forged, 0.75f), NO_KEYS);
        assertEquals(Optional.of(DIPLOMA), read.seal());              // the seal survives the edit...
        assertEquals(MarkReading.ABSENT, read.nameZone());              // ...but the name check does not
    }

    @Test
    void refusesAMalformedCopyId() {
        for (String bad : new String[] {null, "", "9F86D081884C7D65", "9f86d081884c7d6", "3f2a9c1e-5b7d-4e8a-9c21-7d4e5f6a8b90"}) {
            assertThrows(IllegalArgumentException.class, () -> engine.seal(SealLayerTest.page(), DIPLOMA, bad, SUPCOM, NameZoneCheckTest.ZONE));
        }
    }
}