package tn.supcom.eburseal.moteur;

import java.util.Objects;

/** Output of {@link DissimulationEngine#seal}: the marked page, to be handed to ONE recipient. */
public record SealedDocument(DocumentImage image, String diplomaId, String copyId) {

    public SealedDocument {
        Objects.requireNonNull(image, "image");
        Objects.requireNonNull(diplomaId, "diplomaId");
        Objects.requireNonNull(copyId, "copyId");
    }
}
