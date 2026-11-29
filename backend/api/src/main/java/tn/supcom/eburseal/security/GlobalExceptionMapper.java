package tn.supcom.eburseal.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.ExceptionMapper;
import jakarta.ws.rs.ext.Provider;
import tn.supcom.eburseal.audit.CorrelationId;

import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * C2: last-resort handler. Every exception not handled elsewhere becomes an RFC 9457 problem.
 * <ul>
 *   <li>WebApplicationException (404, 405, 415...): its own status, fixed body, and only the
 *       headers that tell the client what to do next;</li>
 *   <li>anything else: 500 with the request's correlationId (C1: the same id as in the
 *       X-Correlation-Id header and the audit log); the details go to the server log only.</li>
 * </ul>
 * A more specific mapper (AuthorizationFailureMapper for 401/403) still takes precedence.
 */
@Provider
public class GlobalExceptionMapper implements ExceptionMapper<Throwable> {

    private static final Logger LOG = Logger.getLogger(GlobalExceptionMapper.class.getName());
    private static final String[] KEPT_HEADERS = {"Allow", "WWW-Authenticate", "Retry-After"};

    @Context
    HttpServletRequest http;

    @Override
    public Response toResponse(Throwable exception) {
        if (exception instanceof WebApplicationException wae && wae.getResponse() != null) {
            Response original = wae.getResponse();
            int status = original.getStatus();
            if (status < 400) {
                return original;                         // not an error (e.g. a redirection)
            }
            Response.ResponseBuilder answer = Response.status(status)
                    .type(AuthorizationFailureMapper.PROBLEM)
                    .entity(ProblemDetails.body(status, null));
            for (String header : KEPT_HEADERS) {
                String value = original.getHeaderString(header);
                if (value != null) {
                    answer.header(header, value);
                }
            }
            return answer.build();
        }
        String correlationId = CorrelationId.of(http).toString();
        // Only the id and the exception type at SEVERE: messages may contain user input.
        LOG.log(Level.SEVERE, "Unhandled error, correlationId={0}, type={1}",
                new Object[] {correlationId, exception.getClass().getName()});
        LOG.log(Level.FINE, "Unhandled error details, correlationId=" + correlationId, exception);
        return Response.status(Response.Status.INTERNAL_SERVER_ERROR)
                .type(AuthorizationFailureMapper.PROBLEM)
                .entity(ProblemDetails.body(500, correlationId))
                .build();
    }
}