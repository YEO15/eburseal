package tn.supcom.eburseal.security;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.security.enterprise.AuthenticationStatus;
import jakarta.security.enterprise.authentication.mechanism.http.HttpAuthenticationMechanism;
import jakarta.security.enterprise.authentication.mechanism.http.HttpMessageContext;
import jakarta.security.enterprise.CallerPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import tn.supcom.eburseal.audit.AuditEventType;
import tn.supcom.eburseal.audit.AuditLog;
import tn.supcom.eburseal.audit.AuditOutcome;
import tn.supcom.eburseal.audit.CorrelationId;
import tn.supcom.eburseal.audit.LogHygiene;
import tn.supcom.eburseal.iam.AccessClaims;
import tn.supcom.eburseal.iam.InvalidTokenException;

import java.util.Set;
import java.util.logging.Logger;

/**
 * Jakarta Security mechanism: reads "Authorization: Bearer &lt;PASETO token&gt;" on every request.
 *
 * <ul>
 *   <li>no header: anonymous request; {@code @PermitAll} resources work, {@code @RolesAllowed}
 *       ones are refused (401, see AuthorizationFailureMapper);</li>
 *   <li>valid token: the caller and its single role are given to the container, which is what
 *       makes {@code @RolesAllowed} meaningful;</li>
 *   <li>any other header (bad scheme, forged, expired token): 401 with the same body,
 *       whatever the reason (the reason goes to the server log only, never the token).</li>
 * </ul>
 */
@ApplicationScoped
public class BearerAuthenticationMechanism implements HttpAuthenticationMechanism {

    /** Request attribute holding the verified claims (institution, expiry...) for resources. */
    public static final String CLAIMS_ATTRIBUTE = "tn.supcom.eburseal.claims";

    private static final Logger LOG = Logger.getLogger(BearerAuthenticationMechanism.class.getName());
    private static final String PREFIX = "Bearer ";

    @Inject
    AuthKeys keys;

    @Inject
    AuditLog audit;

    @Inject
    UserDirectory users;

    @Override
    public AuthenticationStatus validateRequest(HttpServletRequest request, HttpServletResponse response,
                                                HttpMessageContext context) {
        // C1: first code run for every request: its correlation id is created here and sent
        // back on every response, error pages included.
        response.setHeader(CorrelationId.HEADER, CorrelationId.of(request).toString());
        String header = request.getHeader("Authorization");
        if (header == null) {
            return context.doNothing();
        }
        if (header.length() <= PREFIX.length() || !header.regionMatches(true, 0, PREFIX, 0, PREFIX.length())) {
            return unauthorized(request, response, context, "unsupported authorization scheme");
        }
        try {
            AccessClaims claims = keys.tokens().verify(header.substring(PREFIX.length()).strip());
            if (!stillAllowed(claims, users.find(claims.subject()).orElse(null))) {
                return revoked(request, response, context, claims);
            }
            request.setAttribute(CLAIMS_ATTRIBUTE, claims);
            return context.notifyContainerAboutLogin(new CallerPrincipal(claims.subject()), Set.of(claims.role()));
        } catch (InvalidTokenException e) {
            return unauthorized(request, response, context, e.getMessage());
        }
    }

    private AuthenticationStatus unauthorized(HttpServletRequest request, HttpServletResponse response,
                                              HttpMessageContext context, String reason) {
        LOG.fine(() -> "Bearer token refused: " + LogHygiene.neutralize(reason));
        // The token is unverified: its subject is NOT trusted as actor, the token is never logged.
        audit.tryRecord(AuditEventType.TOKEN_REJECTED, AuditOutcome.DENIED, AuditLog.ANONYMOUS,
                endpoint(request), request);
        response.setHeader("WWW-Authenticate", "Bearer error=\"invalid_token\"");
        return context.responseUnauthorized();   // body: WEB-INF/errors/401.json (web.xml)
    }

    /**
     * Task 16, immediate revocation: a valid token is honoured only while its account still
     * exists, is ACTIVE, has the same role and the same institution, and that institution is
     * ACTIVE (UserDirectory applies the same rules as at login). A disabled issuer or a
     * suspended institution loses access at the next request, not when the token expires.
     */
    static boolean stillAllowed(AccessClaims claims, UserDirectory.Account account) {
        return account != null
                && account.login().equals(claims.subject())
                && account.role().equals(claims.role())
                && account.institution().equals(claims.institution());
    }

    /**
     * The token is authentic (its subject can be trusted as actor) but no longer honoured:
     * ACCESS_DENIED rather than TOKEN_REJECTED, which is for forged tokens.
     */
    private AuthenticationStatus revoked(HttpServletRequest request, HttpServletResponse response,
                                         HttpMessageContext context, AccessClaims claims) {
        audit.tryRecord(AuditEventType.ACCESS_DENIED, AuditOutcome.DENIED, claims.subject(),
                endpoint(request), request);
        response.setHeader("WWW-Authenticate", "Bearer error=\"invalid_token\"");
        return context.responseUnauthorized();
    }

    /** "METHOD:/path" inside the API, e.g. "POST:/api/diplomas" (whitelisted by the audit log). */
    public static String endpoint(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return request.getMethod() + ":" + path;
    }
}
