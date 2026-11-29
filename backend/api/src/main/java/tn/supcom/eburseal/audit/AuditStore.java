package tn.supcom.eburseal.audit;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.transaction.Transactional;

import java.util.List;
import java.util.Optional;

/**
 * C1: database access for the audit log. Insert and read only: this class has no update
 * nor delete, and the database account could not run them anyway (deploy/db/audit.sql).
 */
@ApplicationScoped
public class AuditStore {

    private static final int PAGE = 500;

    @PersistenceContext(unitName = "eburseal")
    EntityManager em;

    /**
     * Own transaction (REQUIRES_NEW): an entry is committed even if the caller's work is
     * later rolled back, and a refused request (no transaction at all) is still recorded.
     */
    @Transactional(Transactional.TxType.REQUIRES_NEW)
    public void append(AuditRecord sealed) {
        em.persist(AuditEvent.of(sealed));
    }

    /** Latest entry, or empty for a new log. */
    public Optional<AuditRecord> head() {
        List<AuditEvent> last = em.createQuery("SELECT e FROM AuditEvent e ORDER BY e.seq DESC", AuditEvent.class)
                .setMaxResults(1).getResultList();
        return last.stream().findFirst().map(AuditEvent::toRecord);
    }

    /** Checks the whole chain, page by page (constant memory whatever the size of the log). */
    public AuditChain.Verification verify(AuditChain chain) {
        AuditChain.Verifier verifier = chain.verifier();
        long after = 0;
        while (true) {
            List<AuditEvent> page = em.createQuery(
                            "SELECT e FROM AuditEvent e WHERE e.seq > :after ORDER BY e.seq", AuditEvent.class)
                    .setParameter("after", after).setMaxResults(PAGE).getResultList();
            if (page.isEmpty()) {
                return verifier.result();
            }
            for (AuditEvent event : page) {
                try {
                    verifier.accept(event.toRecord());
                } catch (RuntimeException malformed) {   // a stored field no longer valid: tampering
                    verifier.acceptUnreadable();
                }
                after = event.seq();
            }
        }
    }
}
