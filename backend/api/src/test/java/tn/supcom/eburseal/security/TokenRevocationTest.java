package tn.supcom.eburseal.security;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import tn.supcom.eburseal.iam.AccessClaims;

/** Task 16: a valid token stops working as soon as its account changes. */
class TokenRevocationTest {

    private static final String HASH = "$argon2id$v=19$m=19456,t=2,p=1$c2FsdA$aGFzaA";
    private static final AccessClaims ISSUER = new AccessClaims("alice", Roles.ISSUER, "supcom",
            Instant.parse("2026-12-05T10:00:00Z"), Instant.parse("2026-12-05T10:15:00Z"), "t1");

    @Test
    void unchangedAccountKeepsItsAccess() {
        assertTrue(BearerAuthenticationMechanism.stillAllowed(ISSUER,
                new UserDirectory.Account("alice", Roles.ISSUER, "supcom", HASH)));
    }

    @Test
    void disabledOrSuspendedAccountLosesItAtOnce() {
        // UserDirectory.find gives no account for a disabled account or a suspended institution.
        assertFalse(BearerAuthenticationMechanism.stillAllowed(ISSUER, null));
    }

    @Test
    void roleOrInstitutionChangedInvalidatesOldTokens() {
        assertFalse(BearerAuthenticationMechanism.stillAllowed(ISSUER,
                new UserDirectory.Account("alice", Roles.INSTITUTION_ADMIN, "supcom", HASH)));
        assertFalse(BearerAuthenticationMechanism.stillAllowed(ISSUER,
                new UserDirectory.Account("alice", Roles.ISSUER, "esatic", HASH)));
        assertFalse(BearerAuthenticationMechanism.stillAllowed(ISSUER,
                new UserDirectory.Account("bob", Roles.ISSUER, "supcom", HASH)));
    }
}
