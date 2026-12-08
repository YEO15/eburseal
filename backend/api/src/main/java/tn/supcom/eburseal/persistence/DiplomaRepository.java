package tn.supcom.eburseal.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.TypedQuery;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.transaction.Transactional;
import tn.supcom.eburseal.audit.AuditEventType;
import tn.supcom.eburseal.audit.AuditLog;
import tn.supcom.eburseal.audit.AuditOutcome;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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

    /** What a revocation request found. */
    public enum Revocation {
        /** Revoked now. */
        REVOKED,
        /** Was already revoked: nothing changed (the route still answers 204, idempotent). */
        ALREADY_REVOKED,
        /** Unknown id, or a diploma of another institution: the same answer (no existence oracle). */
        NOT_FOUND
    }

    /**
     * Task 11: revokes diploma {@code id} of {@code institution}. The row is locked
     * (SELECT ... FOR UPDATE) so two requests cannot both write it; the change and its audit
     * entry are in ONE transaction: a revocation that could not be audited does not happen (C1).
     * Envers adds the new state to the history in the same transaction.
     */
    @Transactional
    public Revocation revoke(UUID id, String institution, String actor, HttpServletRequest http) {
        DiplomaRecord record = em.find(DiplomaRecord.class, id, LockModeType.PESSIMISTIC_WRITE);
        if (!DiplomaAccess.canRead(record, institution)) {
            return Revocation.NOT_FOUND;
        }
        if (!record.revoke(Instant.now())) {
            return Revocation.ALREADY_REVOKED;
        }
        em.flush();
        audit.record(AuditEventType.DIPLOMA_REVOKED, AuditOutcome.SUCCESS, actor, id.toString(), http);
        return Revocation.REVOKED;
    }

    /** One diploma of a list, with the number of copies handed out. */
    public record Row(DiplomaRecord diploma, long copies) {
    }

    /**
     * One page of a list. {@code total}: after the filters; {@code issued} and {@code revoked}:
     * of the whole institution, whatever the filters (contract v5.2, section 3).
     */
    public record Page(List<Row> items, long total, long issued, long revoked) {
    }

    /**
     * Task 26: the diplomas of {@code institution} matching {@code query}, newest first.
     * The JPQL text is built only from fixed fragments chosen by the filters present; every value
     * typed by the user is a bound parameter (no injection, C2). The search q is the UNION of
     * three searches: title containing q, exact student number (its holderRef), and reference
     * (beginning of the diploma id).
     */
    public Page list(String institution, DiplomaQuery query, Optional<String> holderRef) {
        StringBuilder where = new StringBuilder(" WHERE d.institution = :institution");
        if ("valid".equals(query.state())) {
            where.append(" AND d.revoked = false");
        } else if ("revoked".equals(query.state())) {
            where.append(" AND d.revoked = true");
        }
        boolean search = query.q() != null;
        Optional<String> reference = search ? query.referencePrefix() : Optional.empty();
        Optional<String> holder = search ? holderRef : Optional.empty();
        if (search) {
            where.append(" AND (LOWER(d.title) LIKE :title ESCAPE '\\'");
            holder.ifPresent(h -> where.append(" OR d.holderRef = :holderRef"));
            reference.ifPresent(r -> where.append(" OR CAST(d.diplomaId AS String) LIKE :reference"));
            where.append(")");
        }
        TypedQuery<DiplomaRecord> select = em.createQuery(
                "SELECT d FROM DiplomaRecord d" + where + " ORDER BY d.issuedAt DESC, d.diplomaId", DiplomaRecord.class);
        TypedQuery<Long> count = em.createQuery("SELECT COUNT(d) FROM DiplomaRecord d" + where, Long.class);
        for (TypedQuery<?> q : List.of(select, count)) {
            q.setParameter("institution", institution);
            if (search) {
                q.setParameter("title", query.titlePattern());
                holder.ifPresent(h -> q.setParameter("holderRef", h));
                reference.ifPresent(r -> q.setParameter("reference", r));
            }
        }
        List<DiplomaRecord> found = select.setFirstResult(query.offset()).setMaxResults(query.size()).getResultList();
        Map<UUID, Long> copies = copies(found);
        List<Row> rows = found.stream().map(d -> new Row(d, copies.getOrDefault(d.id(), 0L))).toList();

        Object[] counts = em.createQuery("""
                        SELECT COUNT(d), COALESCE(SUM(CASE WHEN d.revoked = true THEN 1 ELSE 0 END), 0)
                        FROM DiplomaRecord d WHERE d.institution = :institution""", Object[].class)
                .setParameter("institution", institution)
                .getSingleResult();
        return new Page(rows, count.getSingleResult(),
                ((Number) counts[0]).longValue(), ((Number) counts[1]).longValue());
    }

    /** Number of copies of each diploma of the page: one query for the whole page. */
    private Map<UUID, Long> copies(List<DiplomaRecord> diplomas) {
        Map<UUID, Long> copies = new HashMap<>();
        if (diplomas.isEmpty()) {
            return copies;
        }
        List<Object[]> rows = em.createQuery("""
                        SELECT c.diplomaId, COUNT(c) FROM CopyRecord c
                        WHERE c.diplomaId IN :ids GROUP BY c.diplomaId""", Object[].class)
                .setParameter("ids", diplomas.stream().map(DiplomaRecord::id).toList())
                .getResultList();
        for (Object[] row : rows) {
            copies.put((UUID) row[0], ((Number) row[1]).longValue());
        }
        return copies;
    }
}
