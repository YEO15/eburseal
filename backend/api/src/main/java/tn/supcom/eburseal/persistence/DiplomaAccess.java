package tn.supcom.eburseal.persistence;

import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Access rules for stored diplomas (B2, anti-IDOR / BOLA).
 * Kept apart from the endpoint so they can be unit-tested without a server.
 */
public final class DiplomaAccess {

    private static final Pattern UUID_V4 =
            Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}");

    private DiplomaAccess() {
    }

    /** Diploma id taken from the URL: anything other than a lowercase UUID v4 is refused. */
    public static Optional<UUID> parseId(String raw) {
        if (raw == null || !UUID_V4.matcher(raw).matches()) {
            return Optional.empty();
        }
        return Optional.of(UUID.fromString(raw));
    }

    /** A stored diploma is visible only to staff of the institution that issued it. */
    public static boolean canRead(DiplomaRecord record, String callerInstitution) {
        return record != null && callerInstitution != null
                && record.institution().equals(callerInstitution);
    }
}