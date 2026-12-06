package tn.supcom.eburseal.moteur;

import org.junit.jupiter.api.Test;
import tn.supcom.eburseal.commun.DiplomaStatus;
import tn.supcom.eburseal.commun.IssuedDiploma;
import tn.supcom.eburseal.commun.Verdict;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The whole truth table: 2 x 2 x 3 x 3 x 4 x 3 = 432 cases, each checked against the rules. */
class FailClosedVerdictPolicyTest {

    static final IssuedDiploma DIPLOMA = new IssuedDiploma(
            "3f2a9c1e-5b7d-4e8a-9c21-7d4e5f6a8b90", "supcom",
            "0778ed6a7a7d8b433b0c9ef96781a824bd7ebbccd01d149f7c24af0453e95dce",
            "Licence en Informatique", 2026, "supcom-20261205", "A".repeat(85) + "g");

    private final VerdictPolicy policy = new FailClosedVerdictPolicy();

    record Case(boolean aligned, boolean seal, MarkReading watermark, MarkReading name, Verdict signature,
                DiplomaStatus status) {
        Case(boolean aligned, boolean seal, MarkReading watermark, Verdict signature, DiplomaStatus status) {
            this(aligned, seal, watermark, MarkReading.PRESENT, signature, status);
        }

        Extraction extraction() {
            return new Extraction(aligned, seal ? Optional.of(DIPLOMA) : Optional.empty(), watermark, Optional.empty(), name);
        }
    }

    static List<Case> allCases() {
        List<Case> cases = new ArrayList<>();
        for (boolean aligned : new boolean[] {true, false}) {
            for (boolean seal : new boolean[] {true, false}) {
                for (MarkReading watermark : MarkReading.values()) {
                    for (MarkReading name : MarkReading.values()) {
                        for (Verdict signature : Verdict.values()) {
                            for (DiplomaStatus status : DiplomaStatus.values()) {
                                cases.add(new Case(aligned, seal, watermark, name, signature, status));
                            }
                        }
                    }
                }
            }
        }
        return cases;
    }

    private Verdict decide(Case c) {
        return policy.decide(c.extraction(), c.signature(), c.status());
    }

    @Test
    void theTableHasEveryCase() {
        assertEquals(2 * 2 * 3 * 3 * 4 * 3, allCases().size());
    }

    /** SR-DIM-05: AUTHENTIC in exactly one case, the one where every proof is there. */
    @Test
    void authenticOnlyWhenEveryProofIsThere() {
        for (Case c : allCases()) {
            boolean everything = c.aligned() && c.seal() && c.watermark() == MarkReading.PRESENT
                    && c.name() == MarkReading.PRESENT && c.signature() == Verdict.AUTHENTIC && c.status() == DiplomaStatus.ACTIVE;
            assertEquals(everything, decide(c) == Verdict.AUTHENTIC, c.toString());
        }
    }

    /** REVOKED only for a real diploma: valid signature, mark not missing, registry says revoked. */
    @Test
    void revokedOnlyForARealWithdrawnDiploma() {
        for (Case c : allCases()) {
            boolean real = c.aligned() && c.seal() && c.signature() == Verdict.AUTHENTIC
                    && c.watermark() != MarkReading.ABSENT && c.name() != MarkReading.ABSENT
                    && c.status() == DiplomaStatus.REVOKED;
            assertEquals(real, decide(c) == Verdict.REVOKED, c.toString());
        }
    }

    /** FORGED needs positive evidence: a bad signature, a page without the watermark, or a changed name. */
    @Test
    void forgedOnlyWithEvidence() {
        for (Case c : allCases()) {
            boolean readable = c.aligned() && c.seal();
            boolean evidence = readable && (c.signature() == Verdict.FORGED
                    || (c.signature() == Verdict.AUTHENTIC
                        && (c.watermark() == MarkReading.ABSENT || c.name() == MarkReading.ABSENT)));
            assertEquals(evidence, decide(c) == Verdict.FORGED, c.toString());
        }
    }

    /** Nothing readable: never a conclusion, whatever the other inputs say. */
    @Test
    void anUnreadablePictureIsAlwaysUndetermined() {
        for (Case c : allCases()) {
            if (!c.aligned() || !c.seal()) {
                assertEquals(Verdict.UNDETERMINED, decide(c), c.toString());
            }
        }
        assertEquals(Verdict.UNDETERMINED,
                policy.decide(Extraction.unreadable(), Verdict.AUTHENTIC, DiplomaStatus.ACTIVE));
    }

    /** Fail-closed: weakening any single proof never turns a non-AUTHENTIC answer into AUTHENTIC. */
    @Test
    void lessProofNeverGivesAMoreFavourableAnswer() {
        Case full = new Case(true, true, MarkReading.PRESENT, Verdict.AUTHENTIC, DiplomaStatus.ACTIVE);
        assertEquals(Verdict.AUTHENTIC, decide(full));
        for (Case c : allCases()) {
            if (!c.equals(full)) {
                assertTrue(decide(c) != Verdict.AUTHENTIC, c.toString());
            }
        }
    }

    /** The cases an employer will meet, spelled out. */
    @Test
    void typicalCases() {
        assertEquals(Verdict.FORGED, decide(new Case(true, true, MarkReading.PRESENT, Verdict.FORGED, DiplomaStatus.ACTIVE)));
        assertEquals(Verdict.FORGED, decide(new Case(true, true, MarkReading.ABSENT, Verdict.AUTHENTIC, DiplomaStatus.REVOKED)));
        assertEquals(Verdict.REVOKED, decide(new Case(true, true, MarkReading.PRESENT, Verdict.AUTHENTIC, DiplomaStatus.REVOKED)));
        assertEquals(Verdict.REVOKED, decide(new Case(true, true, MarkReading.UNREADABLE, Verdict.AUTHENTIC, DiplomaStatus.REVOKED)));
        assertEquals(Verdict.UNDETERMINED, decide(new Case(true, true, MarkReading.PRESENT, Verdict.AUTHENTIC, DiplomaStatus.UNKNOWN)));
        assertEquals(Verdict.UNDETERMINED, decide(new Case(true, true, MarkReading.PRESENT, Verdict.UNDETERMINED, DiplomaStatus.ACTIVE)));
        assertEquals(Verdict.UNDETERMINED, decide(new Case(true, true, MarkReading.UNREADABLE, Verdict.AUTHENTIC, DiplomaStatus.ACTIVE)));
        // A real diploma whose name was replaced: FORGED, even if it was also withdrawn.
        assertEquals(Verdict.FORGED, decide(new Case(true, true, MarkReading.PRESENT, MarkReading.ABSENT, Verdict.AUTHENTIC, DiplomaStatus.ACTIVE)));
        assertEquals(Verdict.FORGED, decide(new Case(true, true, MarkReading.PRESENT, MarkReading.ABSENT, Verdict.AUTHENTIC, DiplomaStatus.REVOKED)));
        // A seal made before the name check: never AUTHENTIC.
        assertEquals(Verdict.UNDETERMINED, decide(new Case(true, true, MarkReading.PRESENT, MarkReading.UNREADABLE, Verdict.AUTHENTIC, DiplomaStatus.ACTIVE)));
    }

    @Test
    void refusesMissingInputs() {
        Extraction e = Extraction.unreadable();
        assertThrows(NullPointerException.class, () -> policy.decide(null, Verdict.AUTHENTIC, DiplomaStatus.ACTIVE));
        assertThrows(NullPointerException.class, () -> policy.decide(e, null, DiplomaStatus.ACTIVE));
        assertThrows(NullPointerException.class, () -> policy.decide(e, Verdict.AUTHENTIC, null));
    }
}
