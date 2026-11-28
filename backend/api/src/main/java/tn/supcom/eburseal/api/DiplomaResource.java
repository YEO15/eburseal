package tn.supcom.eburseal.api;

import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import tn.supcom.eburseal.commun.IssueRequest;
import tn.supcom.eburseal.commun.IssuedDiploma;
import tn.supcom.eburseal.iam.AccessClaims;
import tn.supcom.eburseal.security.AuthorizationFailureMapper;
import tn.supcom.eburseal.security.BearerAuthenticationMechanism;
import tn.supcom.eburseal.security.Roles;

import java.security.GeneralSecurityException;
import java.util.Optional;

/** Diploma issuance: reserved to authenticated institution staff (ISSUER). */
@Path("/diplomas")
@RolesAllowed(Roles.ISSUER)
public class DiplomaResource {

    @Inject
    DiplomaKeys keys;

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
        Object claims = http == null ? null : http.getAttribute(BearerAuthenticationMechanism.CLAIMS_ATTRIBUTE);
        if (!(claims instanceof AccessClaims c) || !DiplomaKeys.INSTITUTION.equals(c.institution())) {
            return AuthorizationFailureMapper.problem(Response.Status.FORBIDDEN).build();
        }
        try {
            IssuedDiploma diploma = keys.issuer().issue(request.get());
            return Response.status(Response.Status.CREATED).entity(diploma).build();
        } catch (GeneralSecurityException e) {
            return AuthorizationFailureMapper.problem(Response.Status.INTERNAL_SERVER_ERROR).build();
        }
    }
}