package tn.supcom.eburseal.ids;

import jakarta.inject.Inject;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.container.ContainerRequestContext;
import jakarta.ws.rs.container.ContainerRequestFilter;
import jakarta.ws.rs.container.ContainerResponseContext;
import jakarta.ws.rs.container.ContainerResponseFilter;
import jakarta.ws.rs.container.PreMatching;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.Response;
import jakarta.ws.rs.ext.Provider;
import tn.supcom.eburseal.audit.AuditEventType;
import tn.supcom.eburseal.audit.AuditLog;
import tn.supcom.eburseal.audit.AuditOutcome;
import tn.supcom.eburseal.security.AuthorizationFailureMapper;
import tn.supcom.eburseal.security.BearerAuthenticationMechanism;

/**
 * Applies the intrusion detector's decisions to every API request.
 * <ul>
 *   <li>request (before routing, so unknown routes too): a blocked client or account gets a
 *       plain 403 problem. Not audited one by one: a blocked attacker must not be able to fill
 *       the audit table; the block itself is already recorded (INTRUSION_DETECTED);</li>
 *   <li>response: every 400 (malformed body) becomes an INPUT_REJECTED audit entry, a
 *       detection point for fuzzing and injection attempts.</li>
 * </ul>
 */
@Provider
@PreMatching
public class IntrusionFilter implements ContainerRequestFilter, ContainerResponseFilter {

    @Inject
    IntrusionDetector detector;

    @Inject
    AuditLog audit;

    @Context
    HttpServletRequest http;

    @Override
    public void filter(ContainerRequestContext request) {
        if (detector != null && http != null
                && detector.isBlocked(audit.clientRefOf(http), AuditLog.actorOf(http))) {
            request.abortWith(AuthorizationFailureMapper.problem(Response.Status.FORBIDDEN).build());
        }
    }

    @Override
    public void filter(ContainerRequestContext request, ContainerResponseContext response) {
        if (response.getStatus() == 400 && audit != null && http != null) {
            audit.tryRecord(AuditEventType.INPUT_REJECTED, AuditOutcome.DENIED, AuditLog.actorOf(http),
                    BearerAuthenticationMechanism.endpoint(http), http);
        }
    }
}
