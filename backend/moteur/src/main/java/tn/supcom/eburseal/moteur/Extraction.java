package tn.supcom.eburseal.moteur;

import java.util.Objects;
import java.util.Optional;
import tn.supcom.eburseal.commun.IssuedDiploma;

/**
 * Raw output of {@link DissimulationEngine#extract}: what was read, with no decision taken.
 * The decision is made by {@link VerdictPolicy}, from this result, the signature check and
 * the registry, so each part stays testable on its own.
 *
 * @param aligned     the reference pattern was found and the picture re-aligned (SR-DIM-04)
 * @param seal        the diploma read from the seal, if it could be decoded and decrypted;
 *                    its signature is NOT verified yet
 * @param watermark   the watermark of the institution named in the seal
 * @param copyId      the fingerprint read, if any (to whom this copy was given)
 * @param nameZone    the ink of the name's zone compared with the profile in the seal
 *                    ({@link NameZoneCheck}): ABSENT means the name was changed
 */
public record Extraction(boolean aligned, Optional<IssuedDiploma> seal,
                         MarkReading watermark, Optional<String> copyId, MarkReading nameZone) {

    public Extraction {
        Objects.requireNonNull(seal, "seal");
        Objects.requireNonNull(watermark, "watermark");
        Objects.requireNonNull(copyId, "copyId");
        Objects.requireNonNull(nameZone, "nameZone");
    }

    /** Without the name check (a seal made before it): the name zone is UNREADABLE, never AUTHENTIC. */
    public Extraction(boolean aligned, Optional<IssuedDiploma> seal, MarkReading watermark, Optional<String> copyId) {
        this(aligned, seal, watermark, copyId, MarkReading.UNREADABLE);
    }

    /** Nothing could be read (no reference pattern): the verdict will be UNDETERMINED. */
    public static Extraction unreadable() {
        return new Extraction(false, Optional.empty(), MarkReading.UNREADABLE, Optional.empty());
    }
}
