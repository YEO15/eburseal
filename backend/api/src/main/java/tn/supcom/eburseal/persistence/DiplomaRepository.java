package tn.supcom.eburseal.persistence;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.transaction.Transactional;

import java.util.Optional;
import java.util.UUID;

/**
 * Database access for issued diplomas (B2).
 * Only JPA operations by primary key: no SQL text is ever built from user input.
 * Access control is NOT done here: callers must apply DiplomaAccess.
 */
@ApplicationScoped
public class DiplomaRepository {

    @PersistenceContext(unitName = "eburseal")
    EntityManager em;

    /** Stores a newly issued diploma. A duplicate id makes the transaction fail (primary key). */
    @Transactional
    public void save(DiplomaRecord record) {
        em.persist(record);
    }

    /** Finds a diploma by its id, or empty. */
    public Optional<DiplomaRecord> find(UUID id) {
        return Optional.ofNullable(em.find(DiplomaRecord.class, id));
    }
}