package tn.supcom.eburseal.template;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Task 21: what may be written on a diploma. */
class DiplomaTextTest {

    private static DiplomaText text(String name, String mention, String holder) {
        return new DiplomaText(name, "Master Cybersécurité", Optional.of(mention), LocalDate.of(2026, 12, 9),
                Optional.of(holder));
    }

    @Test
    void realNamesAreAccepted() {
        for (String name : new String[] {"KONÉ Aminata", "N'GUESSAN Kouadio Ange-Emmanuel", "Ɛkɔ Ŋgɔran",
                "Ben Salah Mohamed", "D’ALMEIDA Jean-Paul", "Ouattara Yacouba Jr."}) {
            assertEquals(name, text(name, "", "").name());
        }
    }

    @Test
    void spacesAreTidiedUp() {
        assertEquals("KONÉ Aminata", text("  KONÉ    Aminata ", "", "").name());
    }

    @Test
    void anythingThatCouldHideOrReorderTextIsRefused() {
        for (String bad : new String[] {"", "A", "a".repeat(121), "<b>Koné</b>", "Koné\u202EenoK",
                "Koné\u0000", "=HYPERLINK(1)", "Koné 2", "@Koné"}) {
            assertThrows(IllegalArgumentException.class, () -> text(bad, "", ""), bad);
        }
    }

    @Test
    void studentNumberIsNormalizedAsAgreedWithTask9() {
        assertEquals(Optional.of("ETU-2026-0412"), text("Koné Aminata", "", " etu-2026-0412 ").holderId());
        assertEquals(Optional.of("ETU20260412"), text("Koné Aminata", "", "etu 2026 0412").holderId());
        assertTrue(text("Koné Aminata", "", "").holderId().isEmpty(), "the student number is optional");
        assertThrows(IllegalArgumentException.class, () -> text("Koné Aminata", "", "ETU_2026;DROP"));
    }

    @Test
    void mentionIsOptionalAndChecked() {
        assertEquals(Optional.of("Très bien"), text("Koné Aminata", " Très  bien ", "").mention());
        assertTrue(text("Koné Aminata", "  ", "").mention().isEmpty());
        assertThrows(IllegalArgumentException.class, () -> text("Koné Aminata", "<i>Bien</i>", ""));
    }

    @Test
    void dateMustBePlausible() {
        assertThrows(IllegalArgumentException.class, () -> new DiplomaText("Koné Aminata", "Licence", Optional.empty(),
                LocalDate.of(1900, 1, 1), Optional.empty()));
        assertThrows(IllegalArgumentException.class, () -> new DiplomaText("Koné Aminata", "Licence", Optional.empty(),
                LocalDate.now().plusYears(2), Optional.empty()));
    }
}
