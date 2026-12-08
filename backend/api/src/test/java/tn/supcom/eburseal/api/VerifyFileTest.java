package tn.supcom.eburseal.api;

import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.FormParam;
import jakarta.ws.rs.core.EntityPart;
import jakarta.ws.rs.core.MediaType;
import org.junit.jupiter.api.Test;
import tn.supcom.eburseal.commun.DiplomaStatus;
import tn.supcom.eburseal.commun.IssuedDiploma;
import tn.supcom.eburseal.commun.Verdict;
import tn.supcom.eburseal.moteur.DocumentImage;
import tn.supcom.eburseal.persistence.DiplomaRecord;
import tn.supcom.eburseal.upload.FileKind;
import tn.supcom.eburseal.upload.ValidatedUpload;

import java.awt.image.BufferedImage;
import java.lang.reflect.Method;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/** Task 10: verifying a photo or a PDF (contract v5.2, section 6). */
class VerifyFileTest {

    private static final IssuedDiploma DIPLOMA = new IssuedDiploma(
            "3f2b8c1e-9a4d-4c7b-8e2f-1a2b3c4d5e6f", "supcom", "ab".repeat(32),
            "Licence", 2026, "supcom-20261128", "A".repeat(86));

    private static DiplomaRecord stored(boolean revoked) {
        DiplomaRecord record = DiplomaRecord.of(DIPLOMA, Instant.parse("2026-07-15T10:00:00Z"));
        if (revoked) {
            record.revoke(Instant.parse("2026-12-01T09:30:00Z"));
        }
        return record;
    }

    @Test
    void theFileRouteIsMultipartWithAFilePart() throws Exception {
        Method method = VerifyResource.class.getMethod("verifyFile", EntityPart.class);
        assertArrayEquals(new String[] {MediaType.MULTIPART_FORM_DATA}, method.getAnnotation(Consumes.class).value());
        FormParam part = (FormParam) method.getParameterAnnotations()[0][0];
        assertEquals("file", part.value());
    }

    /** The registry state counts only for EXACTLY the diploma of the seal. */
    @Test
    void theRegistryMustHoldTheSealedDiploma() throws Exception {
        assertEquals(DiplomaStatus.ACTIVE, VerifyResource.status(Optional.of(DIPLOMA), Optional.of(stored(false))));
        assertEquals(DiplomaStatus.REVOKED, VerifyResource.status(Optional.of(DIPLOMA), Optional.of(stored(true))));
        assertEquals(DiplomaStatus.UNKNOWN, VerifyResource.status(Optional.empty(), Optional.of(stored(false))));
        assertEquals(DiplomaStatus.UNKNOWN, VerifyResource.status(Optional.of(DIPLOMA), Optional.empty()));
        IssuedDiploma otherTitle = new IssuedDiploma(DIPLOMA.diplomaId(), DIPLOMA.institution(), DIPLOMA.holderRef(),
                "Master", DIPLOMA.year(), DIPLOMA.kid(), DIPLOMA.signature());
        assertEquals(DiplomaStatus.UNKNOWN, VerifyResource.status(Optional.of(otherTitle), Optional.of(stored(false))));
    }

    /** AUTHENTIC: the diploma as the registry shows it, never the holder, the key or the copy. */
    @Test
    void anAuthenticAnswerShowsOnlyThePublicFacts() throws Exception {
        Map<String, Object> answer = VerifyResource.fileAnswer(Verdict.AUTHENTIC, stored(false), "SUP'COM");
        assertEquals(Set.of("verdict", "diploma"), answer.keySet());
        assertEquals("AUTHENTIC", answer.get("verdict"));
        Map<?, ?> diploma = (Map<?, ?>) answer.get("diploma");
        assertEquals(Set.of("institution", "title", "year", "issuedAt"), diploma.keySet());
        assertEquals("SUP'COM", diploma.get("institution"));
        assertEquals("2026-07-15T10:00:00Z", diploma.get("issuedAt"));
    }

    /** REVOKED: the diploma and the date of its revocation (task 11). */
    @Test
    void aRevokedAnswerGivesTheDate() {
        Map<String, Object> answer = VerifyResource.fileAnswer(Verdict.REVOKED, stored(true), "SUP'COM");
        assertEquals(Set.of("verdict", "diploma", "revokedAt"), answer.keySet());
        assertEquals("2026-12-01T09:30:00Z", answer.get("revokedAt"));
        assertNotNull(answer.get("diploma"));
    }

    /** FORGED or UNDETERMINED: the verdict alone, even if a diploma was found. */
    @Test
    void otherVerdictsShowNothingElse() throws Exception {
        for (Verdict verdict : new Verdict[] {Verdict.FORGED, Verdict.UNDETERMINED}) {
            assertEquals(Set.of("verdict"), VerifyResource.fileAnswer(verdict, stored(false), "SUP'COM").keySet());
        }
        assertEquals(Set.of("verdict"), VerifyResource.fileAnswer(Verdict.UNDETERMINED, null, null).keySet());
    }

    @Test
    void aPictureIsReadAsItIs() throws Exception {
        BufferedImage photo = new BufferedImage(800, 600, BufferedImage.TYPE_INT_RGB);
        DocumentImage page = VerifyResource.picture(new ValidatedUpload.Image(FileKind.JPEG, photo));
        assertEquals(800, page.pixels().getWidth());
        assertEquals(600, page.pixels().getHeight());
    }
}