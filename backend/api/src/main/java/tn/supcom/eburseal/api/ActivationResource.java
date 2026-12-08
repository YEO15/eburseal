package tn.supcom.eburseal.api;

import jakarta.annotation.security.PermitAll;
import jakarta.inject.Inject;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import tn.supcom.eburseal.audit.AuditEventType;
import tn.supcom.eburseal.audit.AuditLog;
import tn.supcom.eburseal.audit.AuditOutcome;
import tn.supcom.eburseal.onboarding.Onboarding;
import tn.supcom.eburseal.onboarding.OnboardingRules;
import tn.supcom.eburseal.security.AuthorizationFailureMapper;
import tn.supcom.eburseal.security.BearerAuthenticationMechanism;

/**
 * Task 15: an activation link is used once to choose a password. Public (the person has no
 * account yet): the token, 256 random bits valid 72 hours, is the only credential.
 *
 * <p>{"token": "...", "password": "&lt;SHA3-224 hex&gt;"} → 201 {"login"}. Unknown, used or
 * expired token, or suspended institution: the same 404, recorded as TOKEN_REJECTED, so the
 * intrusion detector blocks a client that guesses tokens (SE point, 3 in 5 minutes).
 */
@Path("/activation")
@PermitAll
public class ActivationResource {

    private static final Pattern CLIENT_HASH = Pattern.compile("[0-9a-f]{56}");

    @Inject
    Onboarding onboarding;

    @Inject
    AuditLog audit;

    @Context
    HttpServletRequest http;

    @POST
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response activate(String body) {
        Optional<Map<String, String>> json = JsonBodies.strings(body, "token", "password");
        if (json.isEmpty() || !OnboardingRules.wellFormedToken(json.get().get("token"))
                || !CLIENT_HASH.matcher(json.get().get("password")).matches()) {
            return AuthorizationFailureMapper.problem(Response.Status.BAD_REQUEST).build();
        }
        byte[] password = json.get().get("password").getBytes(StandardCharsets.US_ASCII);
        try {
            Optional<Onboarding.Activated> account = onboarding.activate(json.get().get("token"), password);
            if (account.isEmpty()) {
                audit.tryRecord(AuditEventType.TOKEN_REJECTED, AuditOutcome.DENIED, AuditLog.ANONYMOUS,
                        BearerAuthenticationMechanism.endpoint(http), http);
                return AuthorizationFailureMapper.problem(Response.Status.NOT_FOUND).build();
            }
            audit.record(AuditEventType.PRIVILEGE_CHANGE, AuditOutcome.SUCCESS, account.get().login(),
                    "inst:" + account.get().institutionId(), http);
            return Response.status(Response.Status.CREATED).entity(Map.of("login", account.get().login()))
                    .cacheControl(PlatformResource.noStore()).build();
        } catch (Onboarding.RefusedException e) {
            audit.tryRecord(AuditEventType.PRIVILEGE_CHANGE, AuditOutcome.DENIED, AuditLog.ANONYMOUS,
                    BearerAuthenticationMechanism.endpoint(http), http);
            return AuthorizationFailureMapper.problem(Response.Status.CONFLICT).build();
        }
    }
}
