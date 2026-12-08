package tn.supcom.eburseal.api;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Field;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tn.supcom.eburseal.commun.IssuedDiploma;
import tn.supcom.eburseal.persistence.DiplomaRecord;
import tn.supcom.eburseal.persistence.InstitutionRecord;

/** Task 21: what the public page of a diploma (QR code) may reveal. */
class RegistryResourceTest {

    private static final IssuedDiploma DIPLOMA = new IssuedDiploma(
            "3f2b8c1e-9a4d-4c7b-8e2f-1a2b3c4d5e6f", "supcom", "ab".repeat(32),
            "Licence", 2026, "supcom-20261128", "A".repeat(86));
    private static final InstitutionRecord SUPCOM = new InstitutionRecord("supcom", "SUP'COM", "ACTIVE");

    @Test
    void onlyInstitutionTitleYearAndState() {
        Map<String, Object> entry = RegistryResource.entry(DiplomaRecord.of(DIPLOMA, Instant.now()), SUPCOM);
        assertEquals(Set.of("institution", "title", "year", "state"), entry.keySet());   // never holderRef, kid, signature
        assertEquals("SUP'COM", entry.get("institution"));
        assertEquals("VALID", entry.get("state"));
    }

    @Test
    void revokedDiplomaSaysSo() throws Exception {
        DiplomaRecord record = DiplomaRecord.of(DIPLOMA, Instant.now());
        Field revoked = DiplomaRecord.class.getDeclaredField("revoked");
        revoked.setAccessible(true);
        revoked.setBoolean(record, true);
        assertEquals("REVOKED", RegistryResource.entry(record, SUPCOM).get("state"));
    }
}
