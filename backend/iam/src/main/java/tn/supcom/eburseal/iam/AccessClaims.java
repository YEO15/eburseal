package tn.supcom.eburseal.iam;

import java.time.Instant;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * What an access token proves once verified: who (subject), with which role, for which
 * institution, and until when.
 */
public record AccessClaims(String subject, String role, String institution,
                           Instant issuedAt, Instant expiresAt, String tokenId) {

    private static final Pattern SUBJECT = Pattern.compile("[A-Za-z0-9._@-]{1,64}");
    private static final Pattern ROLE = Pattern.compile("[A-Z_]{1,32}");
    /** Same format as IssuedDiploma.institution; empty when the role is not bound to an institution. */
    private static final Pattern INSTITUTION = Pattern.compile("([a-z0-9-]{2,40})?");

    public AccessClaims {
        Objects.requireNonNull(subject, "subject");
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(institution, "institution");
        Objects.requireNonNull(issuedAt, "issuedAt");
        Objects.requireNonNull(expiresAt, "expiresAt");
        Objects.requireNonNull(tokenId, "tokenId");
        if (!SUBJECT.matcher(subject).matches()) {
            throw new IllegalArgumentException("invalid subject");
        }
        if (!ROLE.matcher(role).matches()) {
            throw new IllegalArgumentException("invalid role");
        }
        if (!INSTITUTION.matcher(institution).matches()) {
            throw new IllegalArgumentException("invalid institution");
        }
        if (!expiresAt.isAfter(issuedAt)) {
            throw new IllegalArgumentException("expiry must follow issuance");
        }
    }
}
