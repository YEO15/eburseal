package tn.supcom.eburseal.api;

import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import tn.supcom.eburseal.audit.AuditEventType;
import tn.supcom.eburseal.audit.AuditLog;
import tn.supcom.eburseal.audit.AuditOutcome;
import tn.supcom.eburseal.commun.IssueRequest;
import tn.supcom.eburseal.commun.IssuedDiploma;
import tn.supcom.eburseal.iam.AccessClaims;
import tn.supcom.eburseal.persistence.DiplomaAccess;
import tn.supcom.eburseal.persistence.DiplomaRecord;
import tn.supcom.eburseal.persistence.DiplomaRepository;
import tn.supcom.eburseal.security.AuthorizationFailureMapper;
import tn.supcom.eburseal.security.BearerAuthenticationMechanism;
import tn.supcom.eburseal.security.Roles;

import java.net.URI;
import java.security.GeneralSecurityException;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;

/** Diplomas of an institution: reserved to its authenticated staff (ISSUER). */
@Path("/diplomas")
@RolesAllowed(Roles.ISSUER)
public class DiplomaResource {

    @Inject
    DiplomaKeys keys;

    @Inject
    DiplomaRepository repository;

    @Inject
    AuditLog audit;

    @Context
    HttpServletRequest http;

    @POST
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response issue(String body) {
        // C2: strict reading, a malformed body is a generic 400 (no internal details).
        Optional<IssueRequest> request = JsonBodies.issueRequest(body);
        if (request.isEmpty()) {
            return AuthorizationFailureMapper.problem(Response.Status.BAD_REQUEST).build();
        }
        // A2: an issuer signs only for its own institution (taken from the verified token,
        // never from the request body).
        if (!DiplomaKeys.INSTITUTION.equals(callerInstitution())) {
            audit.tryRecord(AuditEventType.DIPLOMA_ISSUED, AuditOutcome.DENIED, AuditLog.actorOf(http), null, http);
            return AuthorizationFailureMapper.problem(Response.Status.FORBIDDEN).build();
        }
        try {
            IssuedDiploma diploma = keys.issuer().issue(request.get());
            // B2: stored BEFORE being handed out; if storage fails, nothing is returned.
            // A database failure (RuntimeException) is NOT caught here: GlobalExceptionMapper
            // logs it with a correlationId and still answers a bare 500 (C2).
            repository.save(DiplomaRecord.of(diploma, Instant.now()));
            // C1, fail-closed: a diploma that could not be audited is not handed out.
            audit.record(AuditEventType.DIPLOMA_ISSUED, AuditOutcome.SUCCESS, AuditLog.actorOf(http),
                    diploma.diplomaId(), http);
            return Response.created(URI.create("diplomas/" + diploma.diplomaId())).entity(diploma).build();
        } catch (GeneralSecurityException e) {
            return AuthorizationFailureMapper.problem(Response.Status.INTERNAL_SERVER_ERROR).build();
        }
    }

    /**
     * B2, anti-IDOR / BOLA: a diploma is readable only by staff of its own institution.
     * Unknown id and another institution's diploma give the SAME 404 (no existence oracle).
     */
    @GET
    @Path("/{id}")
    @Produces(MediaType.APPLICATION_JSON)
    public Response read(@PathParam("id") String rawId) {
        Optional<DiplomaRecord> record = DiplomaAccess.parseId(rawId).flatMap(repository::find);
        if (record.isEmpty() || !DiplomaAccess.canRead(record.get(), callerInstitution())) {
            // C1: unknown id or another institution's diploma (IDOR attempt): both audited,
            // with the id only if it is well-formed (LogHygiene turns anything else to "invalid").
            audit.tryRecord(AuditEventType.DIPLOMA_READ, AuditOutcome.DENIED, AuditLog.actorOf(http), rawId, http);
            return AuthorizationFailureMapper.problem(Response.Status.NOT_FOUND).build();
        }
        audit.record(AuditEventType.DIPLOMA_READ, AuditOutcome.SUCCESS, AuditLog.actorOf(http), rawId, http);
        return Response.ok(Map.of(
                "diploma", record.get().toDiploma(),
                "revoked", record.get().revoked())).build();
    }

    /** Institution of the authenticated caller, from the verified token only; null if none. */
    private String callerInstitution() {
        Object claims = http == null ? null : http.getAttribute(BearerAuthenticationMechanism.CLAIMS_ATTRIBUTE);
        return claims instanceof AccessClaims c && !c.institution().isEmpty() ? c.institution() : null;
    }
}