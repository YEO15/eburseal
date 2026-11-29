package tn.supcom.eburseal.persistence;

import org.junit.jupiter.api.Test;
import tn.supcom.eburseal.commun.IssuedDiploma;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class DiplomaAccessTest {

    private static final String ID = "3f2b8c1e-9a4d-4c7b-8e2f-1a2b3c4d5e6f";
    private static final DiplomaRecord SUPCOM_RECORD = DiplomaRecord.of(new IssuedDiploma(
            ID, "supcom", "ab".repeat(32), "Licence", 2026, "supcom-20261128", "A".repeat(86)),
            Instant.now());

    @Test
    void validIdIsParsed() {
        assertEquals(ID, DiplomaAccess.parseId(ID).orElseThrow().toString());
    }

    /** The id comes from the URL: every other shape is refused before any database query. */
    @Test
    void hostileIdsAreRefused() {
        for (String raw : new String[] {
                null, "", "1", "../etc/passwd", "' OR '1'='1",
                ID.toUpperCase(),                                  // not lowercase
                "3f2b8c1e-9a4d-1c7b-8e2f-1a2b3c4d5e6f",            // UUID v1 (time-based)
                ID + "x", " " + ID}) {
            assertTrue(DiplomaAccess.parseId(raw).isEmpty(), String.valueOf(raw));
        }
    }

    @Test
    void ownInstitutionCanRead() {
        assertTrue(DiplomaAccess.canRead(SUPCOM_RECORD, "supcom"));
    }

    /** IDOR / BOLA: another institution's staff can never read the diploma. */
    @Test
    void otherInstitutionCannotRead() {
        assertFalse(DiplomaAccess.canRead(SUPCOM_RECORD, "esatic"));
    }

    @Test
    void missingValuesNeverGrantAccess() {
        assertFalse(DiplomaAccess.canRead(null, "supcom"));
        assertFalse(DiplomaAccess.canRead(SUPCOM_RECORD, null));
    }
}