package tn.supcom.eburseal.api;

import jakarta.annotation.security.PermitAll;
import jakarta.inject.Inject;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.OPTIONS;
import jakarta.ws.rs.PATCH;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.Response;
import tn.supcom.eburseal.audit.AuditEventType;
import tn.supcom.eburseal.audit.AuditLog;
import tn.supcom.eburseal.audit.AuditOutcome;
import tn.supcom.eburseal.security.AuthorizationFailureMapper;
import tn.supcom.eburseal.security.BearerAuthenticationMechanism;
import tn.supcom.eburseal.security.ProblemDetails;

/**
 * Decoy (honeypot route): /api/admin does not exist in EburSeal and is linked from nowhere.
 * Only someone exploring the API by guessing reaches it. The answer is byte for byte the
 * 404 of any unknown route (the attacker learns nothing); the visit is audited as
 * DECOY_TOUCHED, which the intrusion detector treats as an intrusion at the first hit.
 * Never reuse this path for a real feature.
 */
@Path("/admin")
@PermitAll
public class DecoyResource {

    @Inject
    AuditLog audit;

    @Context
    HttpServletRequest http;

    // One method per HTTP verb (JAX-RS allows a single verb per method). Every verb must be
    // declared: otherwise OPTIONS answers 200 + Allow and an undeclared verb 405, which both
    // reveal that the route exists. HEAD is served by the GET methods (same 404, no body).
    @GET
    public Response getRoot() {
        return touched();
    }

    @GET
    @Path("{any: .*}")
    public Response getAny() {
        return touched();
    }

    @POST
    public Response postRoot() {
        return touched();
    }

    @POST
    @Path("{any: .*}")
    public Response postAny() {
        return touched();
    }

    @PUT
    public Response putRoot() {
        return touched();
    }

    @PUT
    @Path("{any: .*}")
    public Response putAny() {
        return touched();
    }

    @DELETE
    public Response deleteRoot() {
        return touched();
    }

    @DELETE
    @Path("{any: .*}")
    public Response deleteAny() {
        return touched();
    }

    @PATCH
    public Response patchRoot() {
        return touched();
    }

    @PATCH
    @Path("{any: .*}")
    public Response patchAny() {
        return touched();
    }

    @OPTIONS
    public Response optionsRoot() {
        return touched();
    }

    @OPTIONS
    @Path("{any: .*}")
    public Response optionsAny() {
        return touched();
    }

    private Response touched() {
        audit.tryRecord(AuditEventType.DECOY_TOUCHED, AuditOutcome.DENIED, AuditLog.actorOf(http),
                BearerAuthenticationMechanism.endpoint(http), http);
        return Response.status(Response.Status.NOT_FOUND)
                .type(AuthorizationFailureMapper.PROBLEM)
                .entity(ProblemDetails.body(404, null))
                .build();
    }
}
