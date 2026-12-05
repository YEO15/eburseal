package tn.supcom.eburseal.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import tn.supcom.eburseal.persistence.AccountRecord;
import tn.supcom.eburseal.persistence.InstitutionRecord;

/** The login decision of task 14, without database: fail-closed on every doubtful row. */
class UserDirectoryTest {

    private static final String HASH = "$argon2id$v=19$m=19456,t=2,p=1$c2FsdHNhbHRzYWx0c2FsdA$aGFzaGhhc2hoYXNoaGFzaGhhc2hoYXNoaGFzaGhhc2g";
    private static final InstitutionRecord SUPCOM = new InstitutionRecord("supcom", "SUP'COM", "ACTIVE");

    private static AccountRecord account(String role, String institution, String status) {
        return new AccountRecord("alice", role, institution, HASH, status);
    }

    @Test
    void activeIssuerOfActiveInstitutionCanLogIn() {
        var a = UserDirectory.toAccount(account(Roles.ISSUER, "supcom", "ACTIVE"), SUPCOM).orElseThrow();
        assertEquals("supcom", a.institution());
        assertEquals(Roles.ISSUER, a.role());
    }

    @Test
    void platformRoleHasNoInstitution() {
        var a = UserDirectory.toAccount(account(Roles.AUDITEUR, null, "ACTIVE"), null).orElseThrow();
        assertEquals("", a.institution());
    }

    @Test
    void unknownOrDisabledAccountCannotLogIn() {
        assertTrue(UserDirectory.toAccount(null, null).isEmpty());
        assertTrue(UserDirectory.toAccount(account(Roles.ISSUER, "supcom", "DISABLED"), SUPCOM).isEmpty());
    }

    @Test
    void staffOfSuspendedPendingOrMissingInstitutionCannotLogIn() {
        assertTrue(UserDirectory.toAccount(account(Roles.ISSUER, "supcom", "ACTIVE"),
                new InstitutionRecord("supcom", "SUP'COM", "SUSPENDED")).isEmpty());
        assertTrue(UserDirectory.toAccount(account(Roles.INSTITUTION_ADMIN, "supcom", "ACTIVE"),
                new InstitutionRecord("supcom", "SUP'COM", "PENDING")).isEmpty());
        assertTrue(UserDirectory.toAccount(account(Roles.ISSUER, "supcom", "ACTIVE"), null).isEmpty());
    }

    @Test
    void inconsistentRowsAreRefusedNeverGuessed() {
        // staff role without institution, platform role with one, unknown role, non-Argon2id hash,
        // institution row of another id
        assertTrue(UserDirectory.toAccount(account(Roles.ISSUER, null, "ACTIVE"), null).isEmpty());
        assertTrue(UserDirectory.toAccount(account(Roles.AUDITEUR, "supcom", "ACTIVE"), SUPCOM).isEmpty());
        assertTrue(UserDirectory.toAccount(account("ROOT", null, "ACTIVE"), null).isEmpty());
        assertTrue(UserDirectory.toAccount(
                new AccountRecord("alice", Roles.AUDITEUR, null, "plaintext", "ACTIVE"), null).isEmpty());
        assertTrue(UserDirectory.toAccount(account(Roles.ISSUER, "supcom", "ACTIVE"),
                new InstitutionRecord("esatic", "ESATIC", "ACTIVE")).isEmpty());
    }

    @Test
    void invalidLoginNeverReachesTheDatabase() {
        UserDirectory directory = new UserDirectory();   // em is null: any query would throw
        assertTrue(directory.find(null).isEmpty());
        assertTrue(directory.find("a b").isEmpty());
        assertTrue(directory.find("x' OR '1'='1").isEmpty());
        assertTrue(directory.find("a".repeat(65)).isEmpty());
    }
}
