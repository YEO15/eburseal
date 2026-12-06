package tn.supcom.eburseal.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.transaction.Transactional;
import tn.supcom.eburseal.audit.AuditEventType;
import tn.supcom.eburseal.audit.AuditLog;
import tn.supcom.eburseal.audit.AuditOutcome;

import java.util.Optional;
import java.util.UUID;

/**
 * Database access for issued diplomas (B2).
 * JPA operations by primary key, and one JPQL query whose values are bound as parameters:
 * no SQL text is ever built from user input.
 * Access control is NOT done here: callers must apply DiplomaAccess.
 */
@ApplicationScoped
public class DiplomaRepository {

    @PersistenceContext(unitName = "eburseal")
    EntityManager em;

    @Inject
    AuditLog audit;

    /** Stores a newly issued diploma. A duplicate id makes the transaction fail (primary key). */
    @Transactional
    public void save(DiplomaRecord record) {
        em.persist(record);
    }

    /** Finds a diploma by its id, or empty. */
    public Optional<DiplomaRecord> find(UUID id) {
        return Optional.ofNullable(em.find(DiplomaRecord.class, id));
    }

    /**
     * Task 9 (contract v5.2): the diploma already issued in {@code institution} to this holder,
     * with this title and year, and not revoked; the route answers 409 with its Diploma-Id.
     * The database enforces the same rule (diploma_one_per_holder_idx), so two requests racing
     * each other cannot both succeed.
     */
    public Optional<UUID> findActiveDuplicate(String institution, String holderRef, String title, int year) {
        return em.createQuery("""
                        SELECT d.diplomaId FROM DiplomaRecord d
                        WHERE d.institution = :institution AND d.holderRef = :holderRef
                          AND d.title = :title AND d.issueYear = :year AND d.revoked = false""", UUID.class)
                .setParameter("institution", institution)
                .setParameter("holderRef", holderRef)
                .setParameter("title", title)
                .setParameter("year", year)
                .setMaxResults(1)
                .getResultStream()
                .findFirst();
    }

    /**
     * Task 9: the diploma, its first copy and the audit entry, in ONE transaction: all three or
     * none. The rows are written (flush) before the audit entry, so a refused row (duplicate)
     * fails before anything is audited; an audit failure rolls the diploma back (C1, fail-closed):
     * a diploma that could not be audited is never handed out.
     */
    @Transactional
    public void saveIssued(DiplomaRecord diploma, CopyRecord copy, String actor, HttpServletRequest http) {
        em.persist(diploma);
        em.persist(copy);
        em.flush();
        audit.record(AuditEventType.DIPLOMA_ISSUED, AuditOutcome.SUCCESS, actor, copy.diplomaId().toString(), http);
    }
}