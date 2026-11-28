package tn.supcom.eburseal.security;

import jakarta.ws.rs.ForbiddenException;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.core.SecurityContext;
import jakarta.ws.rs.ext.ExceptionMapper;
import jakarta.ws.rs.ext.Provider;

/**
 * Role check failed ({@code @RolesAllowed}). Answers with an RFC 9457 problem and no detail:
 * <ul>
 *   <li>anonymous caller: 401 + "WWW-Authenticate: Bearer" (log in first);</li>
 *   <li>authenticated caller without the role: 403.</li>
 * </ul>
 * Replaces RESTEasy's default text ("Access forbidden: role not allowed").
 */
@Provider
public class AuthorizationFailureMapper implements ExceptionMapper<ForbiddenException> {

    static final MediaType PROBLEM = new MediaType("application", "problem+json");

    @Context
    SecurityContext security;

    @Override
    public Response toResponse(ForbiddenException exception) {
        if (security == null || security.getUserPrincipal() == null) {
            return problem(Response.Status.UNAUTHORIZED).header("WWW-Authenticate", "Bearer").build();
        }
        return problem(Response.Status.FORBIDDEN).build();
    }

    public static Response.ResponseBuilder problem(Response.Status status) {
        String body = "{\"type\":\"about:blank\",\"title\":\"" + status.getReasonPhrase()
                + "\",\"status\":" + status.getStatusCode() + "}";
        return Response.status(status).type(PROBLEM).entity(body);
    }
}
