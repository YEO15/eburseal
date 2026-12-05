package tn.supcom.eburseal.api;

import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import tn.supcom.eburseal.audit.AuditEventType;
import tn.supcom.eburseal.audit.AuditLog;
import tn.supcom.eburseal.audit.AuditOutcome;
import tn.supcom.eburseal.iam.AccessClaims;
import tn.supcom.eburseal.onboarding.Onboarding;
import tn.supcom.eburseal.onboarding.OnboardingRules;
import tn.supcom.eburseal.security.AuthorizationFailureMapper;
import tn.supcom.eburseal.security.BearerAuthenticationMechanism;
import tn.supcom.eburseal.security.Roles;

/**
 * Task 16: an institution's administrator manages the issuers of HIS institution only.
 *
 * <p>Anti-IDOR: the institution comes from the verified token, never from the URL or the body.
 * An account of another institution is answered exactly like an unknown one (404), and the
 * attempt is recorded as ACCESS_DENIED, which feeds the intrusion detector (ACE2).
 * Every change is audited fail-closed (PRIVILEGE_CHANGE, target: the account concerned).
 */
@Path("/institution/staff")
@RolesAllowed(Roles.INSTITUTION_ADMIN)
public class InstitutionStaffResource {

    @Inject
    Onboarding onboarding;

    @Inject
    AuditLog audit;

    @Context
    HttpServletRequest http;

    @GET
    @Produces(MediaType.APPLICATION_JSON)
    public Response list() {
        Optional<String> institution = callerInstitution();
        if (institution.isEmpty()) {
            return problem(Response.Status.FORBIDDEN);
        }
        Onboarding.Staff staff = onboarding.staff(institution.get());
        List<Map<String, Object>> accounts = staff.accounts().stream()
                .map(a -> Map.<String, Object>of("login", a.login(), "role", a.role(), "status", a.status()))
                .toList();
        List<Map<String, Object>> invitations = staff.invitations().stream()
                .map(InstitutionStaffResource::invitation).toList();
        return Response.ok(Map.of("institutionId", institution.get(), "accounts", accounts, "invitations", invitations))
                .cacheControl(PlatformResource.noStore()).build();
    }

    /** {"login"} → 201 with a single-use activation link for a new issuer. */
    @POST
    @Path("/invitations")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response invite(String body) {
        Optional<String> login = JsonBodies.strings(body, "login").flatMap(j -> OnboardingRules.login(j.get("login")));
        if (login.isEmpty()) {
            return problem(Response.Status.BAD_REQUEST);
        }
        Optional<String> institution = callerInstitution();
        if (institution.isEmpty()) {
            return problem(Response.Status.FORBIDDEN);
        }
        String actor = AuditLog.actorOf(http);
        try {
            Onboarding.Activation a = onboarding.inviteIssuer(institution.get(), login.get(), actor);
            audit.record(AuditEventType.PRIVILEGE_CHANGE, AuditOutcome.SUCCESS, actor, a.login(), http);
            return Response.status(Response.Status.CREATED)
                    .entity(Map.of("login", a.login(), "token", a.token(), "expiresAt", a.expiresAt().toString()))
                    .cacheControl(PlatformResource.noStore()).build();
        } catch (Onboarding.RefusedException e) {
            return refused(e, actor, login.get());
        }
    }

    /** A new link for an issuer's invitation, pending or expired (the old link stops working). */
    @POST
    @Path("/invitations/{login}/renew")
    @Produces(MediaType.APPLICATION_JSON)
    public Response renew(@PathParam("login") String rawLogin) {
        Optional<String> institution = callerInstitution();
        if (institution.isEmpty()) {
            return problem(Response.Status.FORBIDDEN);
        }
        String actor = AuditLog.actorOf(http);
        Optional<String> login = OnboardingRules.login(rawLogin);
        if (login.isEmpty()) {
            return notFound(actor);
        }
        try {
            Onboarding.Activation a = onboarding.renewIssuerInvitation(institution.get(), login.get(), actor);
            audit.record(AuditEventType.PRIVILEGE_CHANGE, AuditOutcome.SUCCESS, actor, a.login(), http);
            return Response.status(Response.Status.CREATED)
                    .entity(Map.of("login", a.login(), "token", a.token(), "expiresAt", a.expiresAt().toString()))
                    .cacheControl(PlatformResource.noStore()).build();
        } catch (Onboarding.RefusedException e) {
            return refused(e, actor, login.get());
        }
    }

    /** An invitation as listed: never its link, only who, which role, and how long it is valid. */
    static Map<String, Object> invitation(Onboarding.PendingInvitation i) {
        return Map.of("login", i.login(), "role", i.role(), "expiresAt", i.expiresAt().toString(),
                "expired", i.expired(), "secondsLeft", i.secondsLeft());
    }

    /** Withdraws a link not used yet. */
    @DELETE
    @Path("/invitations/{login}")
    @Produces(MediaType.APPLICATION_JSON)
    public Response cancel(@PathParam("login") String rawLogin) {
        Optional<String> login = OnboardingRules.login(rawLogin);
        Optional<String> institution = callerInstitution();
        if (institution.isEmpty()) {
            return problem(Response.Status.FORBIDDEN);
        }
        String actor = AuditLog.actorOf(http);
        if (login.isEmpty()) {
            return notFound(actor);
        }
        try {
            onboarding.cancelIssuerInvitation(institution.get(), login.get());
            audit.record(AuditEventType.PRIVILEGE_CHANGE, AuditOutcome.SUCCESS, actor, login.get(), http);
            return Response.noContent().build();
        } catch (Onboarding.RefusedException e) {
            return refused(e, actor, login.get());
        }
    }

    /** {"status": "ACTIVE" | "DISABLED"} for an issuer of the caller's institution. */
    @POST
    @Path("/accounts/{login}/status")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response status(@PathParam("login") String rawLogin, String body) {
        Optional<String> status = JsonBodies.strings(body, "status").flatMap(j -> OnboardingRules.accountStatus(j.get("status")));
        if (status.isEmpty()) {
            return problem(Response.Status.BAD_REQUEST);
        }
        Optional<String> institution = callerInstitution();
        if (institution.isEmpty()) {
            return problem(Response.Status.FORBIDDEN);
        }
        String actor = AuditLog.actorOf(http);
        Optional<String> login = OnboardingRules.login(rawLogin);
        if (login.isEmpty()) {
            return notFound(actor);
        }
        try {
            if (onboarding.changeIssuerStatus(institution.get(), login.get(), status.get())) {
                audit.record(AuditEventType.PRIVILEGE_CHANGE, AuditOutcome.SUCCESS, actor, login.get(), http);
            }
            return Response.ok(Map.of("login", login.get(), "status", status.get()))
                    .cacheControl(PlatformResource.noStore()).build();
        } catch (Onboarding.RefusedException e) {
            return refused(e, actor, login.get());
        }
    }

    private Response refused(Onboarding.RefusedException e, String actor, String login) {
        return switch (e.reason()) {
            case NOT_FOUND -> notFound(actor);
            case CONFLICT, NOT_ACTIVE -> {
                audit.tryRecord(AuditEventType.PRIVILEGE_CHANGE, AuditOutcome.DENIED, actor, login, http);
                yield problem(Response.Status.CONFLICT);
            }
        };
    }

    /** Unknown, or another institution's: one answer, one audit entry (possible IDOR attempt). */
    private Response notFound(String actor) {
        audit.tryRecord(AuditEventType.ACCESS_DENIED, AuditOutcome.DENIED, actor,
                BearerAuthenticationMechanism.endpoint(http), http);
        return problem(Response.Status.NOT_FOUND);
    }

    /** From the verified token only. */
    private Optional<String> callerInstitution() {
        Object claims = http == null ? null : http.getAttribute(BearerAuthenticationMechanism.CLAIMS_ATTRIBUTE);
        return claims instanceof AccessClaims c && !c.institution().isEmpty()
                ? Optional.of(c.institution()) : Optional.empty();
    }

    private static Response problem(Response.Status status) {
        return AuthorizationFailureMapper.problem(status).build();
    }
}
