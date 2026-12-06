package tn.supcom.eburseal.moteur;

import tn.supcom.eburseal.commun.DiplomaStatus;
import tn.supcom.eburseal.commun.Verdict;

import java.util.Objects;

/**
 * Task 7 (SR-DIM-05): the final verdict of a photo, from what the engine read, the check of the
 * seal's signature and the registry. The rules are checked in this order; the first that applies
 * gives the verdict:
 *
 * <ol>
 *   <li>picture not aligned, or no seal read: UNDETERMINED (nothing to judge);</li>
 *   <li>signature FORGED: FORGED (the seal was altered or signed with a wrong key);</li>
 *   <li>signature not AUTHENTIC (UNDETERMINED, or any other value): UNDETERMINED;</li>
 *   <li>watermark ABSENT on a readable picture: FORGED (a valid seal copied onto another page);</li>
 *   <li>name zone ABSENT: FORGED (the name was replaced on a real diploma, {@link NameZoneCheck});</li>
 *   <li>diploma REVOKED in the registry: REVOKED (a real diploma, withdrawn);</li>
 *   <li>diploma not ACTIVE (unknown to the registry): UNDETERMINED;</li>
 *   <li>watermark or name zone not PRESENT (UNREADABLE): UNDETERMINED;</li>
 *   <li>otherwise: AUTHENTIC.</li>
 * </ol>
 *
 * So AUTHENTIC requires ALL of: aligned, a seal, a valid signature, the watermark PRESENT, the
 * name zone PRESENT and the diploma ACTIVE; any missing proof lowers the answer, never raises it (fail-closed).
 *
 * <p>Why REVOKED comes after the watermark check: a seal copied from a revoked diploma onto a
 * forged page is a forgery first. Why an unknown diploma is not FORGED: a valid signature means
 * the institution's key signed it, so the registry, not the holder, is the one to investigate.
 *
 * <p>Pure and stateless: no logging, no access to anything else, safe for concurrent use.
 */
public final class FailClosedVerdictPolicy implements VerdictPolicy {

    @Override
    public Verdict decide(Extraction extraction, Verdict signature, DiplomaStatus status) {
        Objects.requireNonNull(extraction, "extraction");
        Objects.requireNonNull(signature, "signature");
        Objects.requireNonNull(status, "status");
        if (!extraction.aligned() || extraction.seal().isEmpty()) {
            return Verdict.UNDETERMINED;
        }
        if (signature == Verdict.FORGED) {
            return Verdict.FORGED;
        }
        if (signature != Verdict.AUTHENTIC) {
            return Verdict.UNDETERMINED;
        }
        if (extraction.watermark() == MarkReading.ABSENT || extraction.nameZone() == MarkReading.ABSENT) {
            return Verdict.FORGED;
        }
        if (status == DiplomaStatus.REVOKED) {
            return Verdict.REVOKED;
        }
        if (status != DiplomaStatus.ACTIVE || extraction.watermark() != MarkReading.PRESENT
                || extraction.nameZone() != MarkReading.PRESENT) {
            return Verdict.UNDETERMINED;
        }
        return Verdict.AUTHENTIC;
    }
}
