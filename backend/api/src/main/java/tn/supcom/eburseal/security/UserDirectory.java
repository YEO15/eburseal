package tn.supcom.eburseal.security;

import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/**
 * Accounts allowed to log in.
 *
 * <p>TEMPORARY (until task B2, PostgreSQL): accounts are read at startup from a file
 * outside the repository, whose path is given by the system property
 * {@value #FILE_PROPERTY}. One account per line:
 * {@code login:ROLE:institution:$argon2id$...} (institution may be empty).
 * Lines starting with '#' are comments.
 *
 * <p>Fail-closed: no property, no file or an invalid line means fewer accounts, never
 * more. Invalid lines are skipped and reported by line number only (no content in logs).
 */
@ApplicationScoped
public class UserDirectory {

    public static final String FILE_PROPERTY = "eburseal.users.file";

    private static final Logger LOG = Logger.getLogger(UserDirectory.class.getName());
    private static final Pattern LOGIN = Pattern.compile("[A-Za-z0-9._@-]{1,64}");
    private static final Pattern INSTITUTION = Pattern.compile("([a-z0-9-]{2,40})?");
    private static final Set<String> ROLES =
            Set.of(Roles.UTILISATEUR, Roles.ADMINISTRATEUR, Roles.AUDITEUR, Roles.ISSUER);

    /** What is stored for one account. The hash never leaves this package. */
    public record Account(String login, String role, String institution, String passwordHash) {
    }

    private Map<String, Account> accounts = Map.of();

    @PostConstruct
    void init() {
        String file = System.getProperty(FILE_PROPERTY);
        if (file == null || file.isBlank()) {
            LOG.warning("No account file configured (" + FILE_PROPERTY + "): nobody can log in");
            return;
        }
        try {
            accounts = parse(Files.readAllLines(Path.of(file), StandardCharsets.UTF_8));
            LOG.info("Accounts loaded: " + accounts.size());
        } catch (IOException | RuntimeException e) {
            LOG.warning("Account file unreadable: nobody can log in");
        }
    }

    static Map<String, Account> parse(List<String> lines) {
        Map<String, Account> out = new HashMap<>();
        int number = 0;
        for (String raw : lines) {
            number++;
            String line = raw.strip();
            if (line.isEmpty() || line.startsWith("#")) {
                continue;
            }
            String[] f = line.split(":", 4);
            if (f.length != 4 || !LOGIN.matcher(f[0]).matches() || !ROLES.contains(f[1])
                    || !INSTITUTION.matcher(f[2]).matches() || !f[3].startsWith("$argon2id$")
                    || out.containsKey(f[0])) {
                LOG.warning("Account file: line " + number + " ignored (invalid or duplicate)");
                continue;
            }
            out.put(f[0], new Account(f[0], f[1], f[2], f[3]));
        }
        return Map.copyOf(out);
    }

    public Optional<Account> find(String login) {
        return Optional.ofNullable(accounts.get(login));
    }
}
