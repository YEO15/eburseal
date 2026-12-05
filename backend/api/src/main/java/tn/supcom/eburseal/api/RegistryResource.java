package tn.supcom.eburseal.api;

import jakarta.annotation.security.PermitAll;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.util.Map;
import java.util.Optional;
import tn.supcom.eburseal.audit.AuditEventType;
import tn.supcom.eburseal.audit.AuditLog;
import tn.supcom.eburseal.audit.AuditOutcome;
import tn.supcom.eburseal.commun.IssuedDiploma;
import tn.supcom.eburseal.persistence.DiplomaAccess;
import tn.supcom.eburseal.persistence.DiplomaRecord;
import tn.supcom.eburseal.persistence.DiplomaRepository;
import tn.supcom.eburseal.persistence.InstitutionRecord;
import tn.supcom.eburseal.security.AuthorizationFailureMapper;
import tn.supcom.eburseal.security.PublicRateLimit;

/**
 * Task 21: the public page of a diploma, opened from the QR code printed on it.
 *
 * <p>It GUIDES the recruiter and never proves anything: a QR code can be copied onto a forged
 * page. The answer says so implicitly by giving only what the registry knows (institution,
 * title, year, valid or revoked); authenticity comes from the photo (POST /verify).
 *
 * <ul>
 *   <li>minimal data: never the holder (holderRef), the key id, the signature or who issued it;</li>
 *   <li>unknown or malformed id: one bare 404, recorded as REGISTRY_LOOKUP FAILURE (the
 *       intrusion detector blocks a client that tries ids, ENUM_REGISTRY);</li>
 *   <li>at most {@code PublicRateLimit.MAX_PER_CLIENT} lookups per client per window, then 429;</li>
 *   <li>never cached: a revocation shows at once.</li>
 * </ul>
 */
@Path("/registry")
@PermitAll
public class RegistryResource {

    @Inject
    DiplomaRepository repository;

    @Inject
    PublicRateLimit limit;

    @Inject
    AuditLog audit;

    @PersistenceContext(unitName = "eburseal")
    EntityManager em;

    @Context
    HttpServletRequest http;

    @GET
    @Path("/{id}")
    @Produces(MediaType.APPLICATION_JSON)
    public Response lookup(@PathParam("id") String rawId) {
        if (!limit.allow(http == null ? null : http.getRemoteAddr())) {
            return AuthorizationFailureMapper.problem(Response.Status.TOO_MANY_REQUESTS)
                    .header("Retry-After", limit.retryAfter().toSeconds()).build();
        }
        Optional<DiplomaRecord> record = DiplomaAccess.parseId(rawId).flatMap(repository::find);
        if (record.isEmpty()) {
            audit.tryRecord(AuditEventType.REGISTRY_LOOKUP, AuditOutcome.FAILURE, AuditLog.ANONYMOUS, rawId, http);
            return AuthorizationFailureMapper.problem(Response.Status.NOT_FOUND).build();
        }
        audit.tryRecord(AuditEventType.REGISTRY_LOOKUP, AuditOutcome.SUCCESS, AuditLog.ANONYMOUS, rawId, http);
        InstitutionRecord institution = em.find(InstitutionRecord.class, record.get().institution());
        return Response.ok(entry(record.get(), institution))
                .header("Cache-Control", "no-store").build();
    }

    /** What the public may know of a diploma (package-private for unit tests). */
    static Map<String, Object> entry(DiplomaRecord record, InstitutionRecord institution) {
        IssuedDiploma diploma = record.toDiploma();
        return Map.of(
                "institution", institution != null ? institution.name() : diploma.institution(),
                "title", diploma.title(),
                "year", diploma.year(),
                "state", record.revoked() ? "REVOKED" : "VALID");
    }
}
