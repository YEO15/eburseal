package tn.supcom.eburseal.persistence;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CopyRecordTest {

    static final UUID DIPLOMA = UUID.fromString("3f2a9c1e-5b7d-4e8a-9c21-7d4e5f6a8b90");
    static final Instant NOW = Instant.parse("2026-12-07T10:00:00Z");

    @Test
    void keepsWhatItIsGiven() {
        CopyRecord copy = CopyRecord.of("9f86d081884c7d65", DIPLOMA, NOW);
        assertEquals("9f86d081884c7d65", copy.copyId());
        assertEquals(DIPLOMA, copy.diplomaId());
        assertEquals(NOW, copy.issuedAt());
    }

    /** Same rule as the database CHECK: 16 lowercase hex characters, nothing else. */
    @Test
    void refusesAMalformedCopyId() {
        for (String bad : new String[] {null, "", "9F86D081884C7D65", "9f86d081884c7d6", "9f86d081884c7d655",
                "9f86d081884c7d6g", "3f2a9c1e-5b7d-4e8a"}) {
            assertThrows(IllegalArgumentException.class, () -> CopyRecord.of(bad, DIPLOMA, NOW), String.valueOf(bad));
        }
    }

    @Test
    void refusesMissingValues() {
        assertThrows(NullPointerException.class, () -> CopyRecord.of("9f86d081884c7d65", null, NOW));
        assertThrows(NullPointerException.class, () -> CopyRecord.of("9f86d081884c7d65", DIPLOMA, null));
    }
}