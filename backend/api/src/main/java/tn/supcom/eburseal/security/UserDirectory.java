package tn.supcom.eburseal.security;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import tn.supcom.eburseal.persistence.AccountRecord;
import tn.supcom.eburseal.persistence.InstitutionRecord;

/**
 * Accounts allowed to log in (task 14): read from PostgreSQL at EACH login, so a created,
 * disabled or suspended account takes effect at once, without restarting WildFly.
 *
 * <p>Fail-closed: an invalid login, an unknown or disabled account, an account whose
 * institution is missing or not ACTIVE, or a row breaking the rules gives "no account",
 * never a guess. A database failure is not caught: the login answers a generic 500
 * (GlobalExceptionMapper) instead of letting anybody in.
 */
@ApplicationScoped
public class UserDirectory {

    private static final Pattern LOGIN = Pattern.compile("[A-Za-z0-9._@-]{1,64}");
    private static final Set<String> ROLES = Set.of(Roles.UTILISATEUR, Roles.ADMINISTRATEUR,
            Roles.AUDITEUR, Roles.ISSUER, Roles.INSTITUTION_ADMIN);
    private static final Set<String> INSTITUTION_ROLES = Set.of(Roles.ISSUER, Roles.INSTITUTION_ADMIN);

    /** What is needed to log in. The hash never leaves this package. */
    public record Account(String login, String role, String institution, String passwordHash) {
    }

    @PersistenceContext(unitName = "eburseal")
    EntityManager em;

    public Optional<Account> find(String login) {
        if (login == null || !LOGIN.matcher(login).matches()) {
            return Optional.empty();
        }
        AccountRecord account = em.find(AccountRecord.class, login);
        if (account == null || account.institutionId() == null) {
            return toAccount(account, null);
        }
        return toAccount(account, em.find(InstitutionRecord.class, account.institutionId()));
    }

    /**
     * The decision, without database (unit-tested): an account may log in only if it is
     * ACTIVE, has a known role, belongs to an ACTIVE institution when its role requires one,
     * and to none otherwise.
     */
    static Optional<Account> toAccount(AccountRecord account, InstitutionRecord institution) {
        if (account == null || !AccountRecord.ACTIVE.equals(account.status())
                || !ROLES.contains(account.role())
                || account.passwordHash() == null || !account.passwordHash().startsWith("$argon2id$")) {
            return Optional.empty();
        }
        boolean needsInstitution = INSTITUTION_ROLES.contains(account.role());
        if (needsInstitution != (account.institutionId() != null)) {
            return Optional.empty();
        }
        if (needsInstitution && (institution == null
                || !InstitutionRecord.ACTIVE.equals(institution.status())
                || !account.institutionId().equals(institution.institutionId()))) {
            return Optional.empty();
        }
        return Optional.of(new Account(account.login(), account.role(),
                needsInstitution ? account.institutionId() : "", account.passwordHash()));
    }
}
