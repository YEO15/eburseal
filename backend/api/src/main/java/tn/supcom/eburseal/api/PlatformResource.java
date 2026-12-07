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
import jakarta.ws.rs.core.CacheControl;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import tn.supcom.eburseal.audit.AuditEventType;
import tn.supcom.eburseal.audit.AuditLog;
import tn.supcom.eburseal.audit.AuditOutcome;
import tn.supcom.eburseal.onboarding.Onboarding;
import tn.supcom.eburseal.onboarding.OnboardingRules;
import tn.supcom.eburseal.security.AuthorizationFailureMapper;
import tn.supcom.eburseal.security.Roles;

/**
 * Task 15: institutions, managed by the platform administrator only.
 * Not under /admin: that path is the intrusion detector's decoy (DecoyResource).
 *
 * <p>Every change is audited fail-closed (PRIVILEGE_CHANGE, target "inst:&lt;id&gt;"): the
 * change is committed first, then recorded; if it cannot be recorded, the answer is a 500 and
 * the activation link is NOT handed out (it can be issued again with /admins).
 */
@Path("/platform/institutions")
@RolesAllowed(Roles.ADMINISTRATEUR)
public class PlatformResource {

    @Inject
    Onboarding onboarding;

    @Inject
    AuditLog audit;

    @Context
    HttpServletRequest http;

    @GET
    @Produces(MediaType.APPLICATION_JSON)
    public Response list() {
        List<Map<String, Object>> institutions = onboarding.list().stream().map(i -> {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("institutionId", i.institutionId());
            row.put("name", i.name());
            row.put("status", i.status());
            if (i.kid() != null) {
                row.put("kid", i.kid());
            }
            row.put("pendingAdmins", i.pendingAdmins().stream().map(InstitutionStaffResource::invitation).toList());
            return row;
        }).toList();
        return Response.ok(Map.of("institutions", institutions)).cacheControl(noStore()).build();
    }

    /** {"institutionId", "name", "adminLogin"} → 201 with the key id and the activation link token. */
    @POST
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response create(String body) {
        Optional<Map<String, String>> json = JsonBodies.strings(body, "institutionId", "name", "adminLogin");
        Optional<String> id = json.flatMap(j -> OnboardingRules.institutionId(j.get("institutionId")));
        Optional<String> name = json.flatMap(j -> OnboardingRules.name(j.get("name")));
        Optional<String> login = json.flatMap(j -> OnboardingRules.login(j.get("adminLogin")));
        if (id.isEmpty() || name.isEmpty() || login.isEmpty()) {
            return problem(Response.Status.BAD_REQUEST);
        }
        String actor = AuditLog.actorOf(http);
        try {
            Onboarding.Created created = onboarding.createInstitution(id.get(), name.get(), login.get(), actor);
            audit.record(AuditEventType.PRIVILEGE_CHANGE, AuditOutcome.SUCCESS, actor, target(id.get()), http);
            Map<String, Object> answer = new LinkedHashMap<>();
            answer.put("institutionId", created.institutionId());
            answer.put("kid", created.kid());
            answer.put("activation", activation(created.activation()));
            return Response.status(Response.Status.CREATED).entity(answer).cacheControl(noStore()).build();
        } catch (Onboarding.RefusedException e) {
            return refused(e, actor, id.get());
        }
    }

    /** {"status": "ACTIVE" | "SUSPENDED"}. */
    @POST
    @Path("/{id}/status")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response status(@PathParam("id") String rawId, String body) {
        Optional<String> id = OnboardingRules.institutionId(rawId);
        Optional<String> status = JsonBodies.strings(body, "status").flatMap(j -> OnboardingRules.status(j.get("status")));
        if (id.isEmpty() || status.isEmpty()) {
            return problem(Response.Status.BAD_REQUEST);
        }
        String actor = AuditLog.actorOf(http);
        try {
            if (onboarding.changeStatus(id.get(), status.get())) {
                audit.record(AuditEventType.PRIVILEGE_CHANGE, AuditOutcome.SUCCESS, actor, target(id.get()), http);
            }
            return Response.ok(Map.of("institutionId", id.get(), "status", status.get())).cacheControl(noStore()).build();
        } catch (Onboarding.RefusedException e) {
            return refused(e, actor, id.get());
        }
    }

    /**
     * Creates or renews the institution's signing key (no body) → 200 {"institutionId", "kid",
     * "retired"?}. ACTIVE institution only (409 otherwise, 404 unknown). The key itself never
     * leaves the vault; the audit records who made which key id.
     */
    @POST
    @Path("/{id}/key")
    @Produces(MediaType.APPLICATION_JSON)
    public Response rotateKey(@PathParam("id") String rawId) {
        Optional<String> id = OnboardingRules.institutionId(rawId);
        if (id.isEmpty()) {
            return problem(Response.Status.BAD_REQUEST);
        }
        String actor = AuditLog.actorOf(http);
        try {
            Onboarding.Rotated rotated = onboarding.rotateKey(id.get());
            audit.record(AuditEventType.KEY_ROTATION, AuditOutcome.SUCCESS, actor, rotated.kid(), http);
            Map<String, Object> answer = new LinkedHashMap<>();
            answer.put("institutionId", id.get());
            answer.put("kid", rotated.kid());
            rotated.retired().ifPresent(kid -> answer.put("retired", kid));
            return Response.ok(answer).cacheControl(noStore()).build();
        } catch (Onboarding.RefusedException e) {
            audit.tryRecord(AuditEventType.KEY_ROTATION, AuditOutcome.DENIED, actor, target(id.get()), http);
            return problem(e.reason() == Onboarding.Refusal.NOT_FOUND ? Response.Status.NOT_FOUND : Response.Status.CONFLICT);
        }
    }

    /** {"login"} → 201 with a new activation link for an administrator of this institution. */
    @POST
    @Path("/{id}/admins")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response inviteAdmin(@PathParam("id") String rawId, String body) {
        Optional<String> id = OnboardingRules.institutionId(rawId);
        Optional<String> login = JsonBodies.strings(body, "login").flatMap(j -> OnboardingRules.login(j.get("login")));
        if (id.isEmpty() || login.isEmpty()) {
            return problem(Response.Status.BAD_REQUEST);
        }
        String actor = AuditLog.actorOf(http);
        try {
            Onboarding.Activation activation = onboarding.inviteAdmin(id.get(), login.get(), actor);
            audit.record(AuditEventType.PRIVILEGE_CHANGE, AuditOutcome.SUCCESS, actor, target(id.get()), http);
            return Response.status(Response.Status.CREATED).entity(activation(activation)).cacheControl(noStore()).build();
        } catch (Onboarding.RefusedException e) {
            return refused(e, actor, id.get());
        }
    }

    /** Withdraws an administrator's link not used yet (sent to the wrong person, for instance). */
    @DELETE
    @Path("/{id}/invitations/{login}")
    @Produces(MediaType.APPLICATION_JSON)
    public Response cancelInvitation(@PathParam("id") String rawId, @PathParam("login") String rawLogin) {
        Optional<String> id = OnboardingRules.institutionId(rawId);
        Optional<String> login = OnboardingRules.login(rawLogin);
        if (id.isEmpty() || login.isEmpty()) {
            return problem(Response.Status.NOT_FOUND);
        }
        String actor = AuditLog.actorOf(http);
        try {
            onboarding.cancelAdminInvitation(id.get(), login.get());
            audit.record(AuditEventType.PRIVILEGE_CHANGE, AuditOutcome.SUCCESS, actor, login.get(), http);
            return Response.noContent().build();
        } catch (Onboarding.RefusedException e) {
            return refused(e, actor, id.get());
        }
    }

    /** A new link for an administrator's invitation, pending or expired (the old link stops working). */
    @POST
    @Path("/{id}/invitations/{login}/renew")
    @Produces(MediaType.APPLICATION_JSON)
    public Response renewInvitation(@PathParam("id") String rawId, @PathParam("login") String rawLogin) {
        Optional<String> id = OnboardingRules.institutionId(rawId);
        Optional<String> login = OnboardingRules.login(rawLogin);
        if (id.isEmpty() || login.isEmpty()) {
            return problem(Response.Status.NOT_FOUND);
        }
        String actor = AuditLog.actorOf(http);
        try {
            Onboarding.Activation a = onboarding.renewAdminInvitation(id.get(), login.get(), actor);
            audit.record(AuditEventType.PRIVILEGE_CHANGE, AuditOutcome.SUCCESS, actor, login.get(), http);
            return Response.status(Response.Status.CREATED).entity(activation(a)).cacheControl(noStore()).build();
        } catch (Onboarding.RefusedException e) {
            return refused(e, actor, id.get());
        }
    }

    private Response refused(Onboarding.RefusedException e, String actor, String id) {
        audit.tryRecord(AuditEventType.PRIVILEGE_CHANGE, AuditOutcome.DENIED, actor, target(id), http);
        return problem(switch (e.reason()) {
            case NOT_FOUND -> Response.Status.NOT_FOUND;
            case CONFLICT, NOT_ACTIVE -> Response.Status.CONFLICT;
        });
    }

    private static Map<String, Object> activation(Onboarding.Activation a) {
        return Map.of("login", a.login(), "token", a.token(), "expiresAt", a.expiresAt().toString());
    }

    private static String target(String institutionId) {
        return "inst:" + institutionId;
    }

    static CacheControl noStore() {
        CacheControl noStore = new CacheControl();
        noStore.setNoStore(true);
        return noStore;
    }

    private static Response problem(Response.Status status) {
        return AuthorizationFailureMapper.problem(status).build();
    }
}
