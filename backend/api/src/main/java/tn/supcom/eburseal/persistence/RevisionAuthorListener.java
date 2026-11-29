package tn.supcom.eburseal.persistence;

import jakarta.enterprise.context.ContextNotActiveException;
import jakarta.enterprise.inject.spi.CDI;
import jakarta.servlet.http.HttpServletRequest;
import org.hibernate.envers.RevisionListener;
import tn.supcom.eburseal.audit.AuditLog;
import tn.supcom.eburseal.audit.CorrelationId;

/**
 * Called by Envers just before a revision is inserted: records who made the change (the subject
 * of the verified token, never a value sent by the client) and the request's correlation id.
 * Envers creates this object itself, so the current request is looked up through CDI.
 */
public class RevisionAuthorListener implements RevisionListener {

    /** Actor of a change made outside any HTTP request (none today; e.g. a future batch job). */
    static final String SYSTEM = "system";

    @Override
    public void newRevision(Object revisionEntity) {
        Revision revision = (Revision) revisionEntity;
        try {
            HttpServletRequest request = CDI.current().select(HttpServletRequest.class).get();
            revision.attribute(AuditLog.actorOf(request), CorrelationId.of(request));
        } catch (ContextNotActiveException e) {
            // No HTTP request in progress: the only expected failure here, not a bug.
            revision.attribute(SYSTEM, CorrelationId.of(null));
        }
    }
}