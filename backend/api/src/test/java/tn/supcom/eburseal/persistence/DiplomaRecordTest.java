package tn.supcom.eburseal.persistence;

import org.junit.jupiter.api.Test;
import tn.supcom.eburseal.commun.IssuedDiploma;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class DiplomaRecordTest {

    private static final IssuedDiploma DIPLOMA = new IssuedDiploma(
            "3f2b8c1e-9a4d-4c7b-8e2f-1a2b3c4d5e6f", "supcom", "ab".repeat(32),
            "Licence", 2026, "supcom-20261128", "A".repeat(86));

    /** What is stored is exactly what was signed. */
    @Test
    void roundTripKeepsTheSignedDiploma() {
        assertEquals(DIPLOMA, DiplomaRecord.of(DIPLOMA, Instant.now()).toDiploma());
    }

    @Test
    void newRecordIsNotRevoked() {
        DiplomaRecord record = DiplomaRecord.of(DIPLOMA, Instant.now());
        assertFalse(record.revoked());
        assertEquals("supcom", record.institution());
    }

    @Test
    void missingValuesAreRejected() {
        assertThrows(NullPointerException.class, () -> DiplomaRecord.of(null, Instant.now()));
        assertThrows(NullPointerException.class, () -> DiplomaRecord.of(DIPLOMA, null));
    }

    /** Signed data can never be changed through the entity: no public setter exists. */
    @Test
    void entityHasNoPublicSetter() {
        for (Method m : DiplomaRecord.class.getDeclaredMethods()) {
            assertFalse(Modifier.isPublic(m.getModifiers()) && m.getName().startsWith("set"), m.getName());
        }
    }
}