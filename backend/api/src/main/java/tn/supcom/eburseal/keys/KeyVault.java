package tn.supcom.eburseal.keys;

import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.Initialized;
import jakarta.enterprise.event.Observes;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.transaction.Transactional;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.logging.Logger;
import java.util.regex.Pattern;
import tn.supcom.eburseal.commun.keys.InstitutionKeys;
import tn.supcom.eburseal.commun.keys.KeyLookup;
import tn.supcom.eburseal.commun.keys.KeyStatus;
import tn.supcom.eburseal.commun.keys.PlatformKeys;
import tn.supcom.eburseal.persistence.InstitutionRecord;
import tn.supcom.eburseal.security.SigningKeys;

/**
 * Task 13: the institutions' keys, sealed in PostgreSQL, given out only through the Step 0
 * interfaces. Fail-closed: no master key, no application (except the explicit development mode).
 *
 * <ul>
 *   <li>{@link #activeFor}: the signing keys of an ACTIVE institution, from its ACTIVE key
 *       only (issuance, task 9). Unknown or suspended institution: empty.</li>
 *   <li>{@link #lookup}: the verification keys of any key id, retired or of a suspended
 *       institution included, so that every diploma ever issued stays verifiable (task 10).</li>
 *   <li>{@link #platform}: the platform keys (engine construction).</li>
 *   <li>{@link #rotate}: a new ACTIVE key, the previous one RETIRED in the same transaction
 *       (approval of an institution, task 15; rotation).</li>
 * </ul>
 */
@ApplicationScoped
public class KeyVault {

    public static final String MASTER_PROPERTY = "eburseal.keys.master";

    private static final Logger LOG = Logger.getLogger(KeyVault.class.getName());
    private static final Pattern INSTITUTION = Pattern.compile("[a-z0-9-]{2,40}");
    private static final Pattern KID = Pattern.compile("[a-z0-9-]{2,40}-[0-9]{8}(-[0-9]{1,3})?");
    private static final DateTimeFormatter DAY = DateTimeFormatter.BASIC_ISO_DATE;

    @PersistenceContext(unitName = "eburseal")
    EntityManager em;

    private VaultCrypto crypto;

    @PostConstruct
    void init() {
        crypto = new VaultCrypto(master(System::getProperty));
    }

    /** Loaded at deployment rather than at the first request: a missing master key stops it. */
    void onStart(@Observes @Initialized(ApplicationScoped.class) Object event) {
        platform();
    }

    static byte[] master(Function<String, String> properties) {
        String value = properties.apply(MASTER_PROPERTY);
        if (value == null && SigningKeys.EPHEMERAL.equals(properties.apply(SigningKeys.MODE_PROPERTY))) {
            LOG.warning("EPHEMERAL master key: development only, sealed keys unreadable after a restart");
            byte[] random = new byte[32];
            new SecureRandom().nextBytes(random);
            return random;
        }
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("Missing " + MASTER_PROPERTY + " (run deploy/wildfly/secrets.sh)");
        }
        if (value.startsWith("${")) {
            throw new IllegalStateException(MASTER_PROPERTY + " was not resolved by the server");
        }
        byte[] master;
        try {
            master = Base64.getUrlDecoder().decode(value.strip());
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException(MASTER_PROPERTY + " is not base64url");
        }
        if (master.length != 32) {
            Arrays.fill(master, (byte) 0);
            throw new IllegalStateException(MASTER_PROPERTY + " must decode to 32 bytes");
        }
        return master;
    }

    public PlatformKeys platform() {
        return crypto.platform();
    }

    public Optional<InstitutionKeys> activeFor(String institution) {
        if (institution == null || !INSTITUTION.matcher(institution).matches()) {
            return Optional.empty();
        }
        InstitutionRecord owner = em.find(InstitutionRecord.class, institution);
        if (owner == null || !InstitutionRecord.ACTIVE.equals(owner.status())) {
            return Optional.empty();
        }
        return active(institution).map(crypto::signing);
    }

    public KeyLookup lookup() {
        return kid -> {
            if (kid == null || !KID.matcher(kid).matches()) {
                return Optional.empty();
            }
            InstitutionKeyRecord key = em.find(InstitutionKeyRecord.class, kid);
            if (key == null) {
                return Optional.empty();
            }
            InstitutionRecord owner = em.find(InstitutionRecord.class, key.institutionId());
            KeyStatus status = owner != null && !InstitutionRecord.ACTIVE.equals(owner.status())
                    ? KeyStatus.SUSPENDED
                    : InstitutionKeyRecord.RETIRED.equals(key.status()) ? KeyStatus.RETIRED : KeyStatus.ACTIVE;
            return Optional.of(crypto.verification(key, status));
        };
    }

    /** Task 15: the id of the institution's ACTIVE key, for the platform administrator's list. */
    public Optional<String> activeKid(String institution) {
        if (institution == null || !INSTITUTION.matcher(institution).matches()) {
            return Optional.empty();
        }
        return active(institution).map(InstitutionKeyRecord::kid);
    }

    /** Creates the institution's new ACTIVE key and retires the previous one. Returns its kid. */
    @Transactional
    public String rotate(String institution) {
        if (institution == null || !INSTITUTION.matcher(institution).matches()
                || em.find(InstitutionRecord.class, institution) == null) {
            throw new IllegalArgumentException("unknown institution");
        }
        Optional<InstitutionKeyRecord> previous = active(institution);
        previous.ifPresent(key -> {
            key.retire(Instant.now());
            em.flush();                                // the unique ACTIVE index is checked row by row
        });
        String kid = newKid(institution);
        em.persist(crypto.create(kid, institution));
        LOG.info("Key " + kid + " created for " + institution
                + previous.map(key -> ", " + key.kid() + " retired").orElse(""));
        return kid;
    }

    private Optional<InstitutionKeyRecord> active(String institution) {
        List<InstitutionKeyRecord> found = em.createQuery(
                        "SELECT k FROM InstitutionKeyRecord k WHERE k.institutionId = :i AND k.status = :s",
                        InstitutionKeyRecord.class)
                .setParameter("i", institution)
                .setParameter("s", InstitutionKeyRecord.ACTIVE)
                .getResultList();
        return found.stream().findFirst();
    }

    private String newKid(String institution) {
        String base = institution + "-" + LocalDate.now(ZoneOffset.UTC).format(DAY);
        if (em.find(InstitutionKeyRecord.class, base) == null) {
            return base;
        }
        for (int n = 2; n <= 999; n++) {
            if (em.find(InstitutionKeyRecord.class, base + "-" + n) == null) {
                return base + "-" + n;
            }
        }
        throw new IllegalStateException("too many keys created today for " + institution);
    }
}
