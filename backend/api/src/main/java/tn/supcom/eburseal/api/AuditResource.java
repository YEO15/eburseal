package tn.supcom.eburseal.api;

import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import tn.supcom.eburseal.audit.AuditChain;
import tn.supcom.eburseal.audit.AuditEventType;
import tn.supcom.eburseal.audit.AuditLog;
import tn.supcom.eburseal.audit.AuditOutcome;
import tn.supcom.eburseal.security.Roles;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * C1: integrity check of the audit log, reserved to auditors (AUDITEUR).
 * Answers whether the HMAC chain is intact and where it breaks; never the entries themselves.
 * The check is itself audited.
 */
@Path("/audit")
@RolesAllowed(Roles.AUDITEUR)
public class AuditResource {

    @Inject
    AuditLog audit;

    @Context
    HttpServletRequest http;

    @GET
    @Path("/integrity")
    @Produces(MediaType.APPLICATION_JSON)
    public Response integrity() {
        AuditChain.Verification v = audit.verify();
        audit.record(AuditEventType.AUDIT_CHECKED, v.intact() ? AuditOutcome.SUCCESS : AuditOutcome.FAILURE,
                AuditLog.actorOf(http), "chain", http);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", v.intact() ? "INTACT" : "BROKEN");
        body.put("entries", v.entries());
        if (!v.intact()) {
            body.put("firstInvalidSeq", v.firstInvalidSeq());
        }
        return Response.ok(body).build();
    }
}
