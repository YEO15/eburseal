package tn.supcom.eburseal.security;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.security.enterprise.AuthenticationStatus;
import jakarta.security.enterprise.authentication.mechanism.http.HttpAuthenticationMechanism;
import jakarta.security.enterprise.authentication.mechanism.http.HttpMessageContext;
import jakarta.security.enterprise.CallerPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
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

    @Override
    public AuthenticationStatus validateRequest(HttpServletRequest request, HttpServletResponse response,
                                                HttpMessageContext context) {
        String header = request.getHeader("Authorization");
        if (header == null) {
            return context.doNothing();
        }
        if (header.length() <= PREFIX.length() || !header.regionMatches(true, 0, PREFIX, 0, PREFIX.length())) {
            return unauthorized(response, context, "unsupported authorization scheme");
        }
        try {
            AccessClaims claims = keys.tokens().verify(header.substring(PREFIX.length()).strip());
            request.setAttribute(CLAIMS_ATTRIBUTE, claims);
            return context.notifyContainerAboutLogin(new CallerPrincipal(claims.subject()), Set.of(claims.role()));
        } catch (InvalidTokenException e) {
            return unauthorized(response, context, e.getMessage());
        }
    }

    private static AuthenticationStatus unauthorized(HttpServletResponse response, HttpMessageContext context,
                                                     String reason) {
        LOG.fine(() -> "Bearer token refused: " + reason);
        response.setHeader("WWW-Authenticate", "Bearer error=\"invalid_token\"");
        return context.responseUnauthorized();   // body: WEB-INF/errors/401.json (web.xml)
    }
}
