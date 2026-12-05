package tn.supcom.eburseal.api;

import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.json.Json;
import jakarta.json.JsonObject;
import jakarta.json.JsonString;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.CacheControl;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import tn.supcom.eburseal.audit.AuditEventType;
import tn.supcom.eburseal.audit.AuditLog;
import tn.supcom.eburseal.audit.AuditOutcome;
import tn.supcom.eburseal.iam.AccessClaims;
import tn.supcom.eburseal.security.AuthorizationFailureMapper;
import tn.supcom.eburseal.security.BearerAuthenticationMechanism;
import tn.supcom.eburseal.security.Roles;
import tn.supcom.eburseal.template.DiplomaText;
import tn.supcom.eburseal.template.StrictJson;
import tn.supcom.eburseal.template.TemplateLayout;
import tn.supcom.eburseal.template.TemplateRecord;
import tn.supcom.eburseal.template.TemplateService;
import tn.supcom.eburseal.upload.RejectedUploadException;
import tn.supcom.eburseal.upload.UploadLimits;
import tn.supcom.eburseal.upload.UploadPurpose;
import tn.supcom.eburseal.upload.UploadValidator;
import tn.supcom.eburseal.upload.ValidatedUpload;

/**
 * Task 21: the diploma template of the caller's institution. The institution comes from the
 * verified token only: there is no institution in any path or body, so no IDOR is possible.
 *
 * <ul>
 *   <li>its administrator uploads the background (PDF, PNG or JPEG, validated by task 12) and
 *       places the fields; each change is audited (TEMPLATE_CHANGE);</li>
 *   <li>its administrator and its issuers see the template and previews of filled-in diplomas
 *       (small JPEG, never the full page; the name in a preview is not stored or logged).</li>
 * </ul>
 */
@Path("/institution/template")
public class TemplateResource {

    private static final int MAX_JSON_CHARS = 4096;
    private static final Set<String> TEXT_KEYS = Set.of("name", "title", "mention", "issuedOn", "holderId");

    @Inject
    TemplateService templates;

    private final UploadValidator validator = new UploadValidator();

    @Inject
    AuditLog audit;

    @Context
    HttpServletRequest http;

    @GET
    @RolesAllowed({Roles.INSTITUTION_ADMIN, Roles.ISSUER})
    @Produces(MediaType.APPLICATION_JSON)
    public Response read() {
        Optional<String> institution = callerInstitution();
        if (institution.isEmpty()) {
            return problem(Response.Status.FORBIDDEN);
        }
        Optional<TemplateRecord> template = templates.find(institution.get());
        JsonObject body = template.map(t -> Json.createObjectBuilder()
                        .add("configured", true).add("width", t.width()).add("height", t.height())
                        .add("layout", TemplateService.layoutOf(t).toJson())
                        .add("updatedAt", t.updatedAt().toString()).build())
                .orElseGet(() -> Json.createObjectBuilder().add("configured", false)
                        .add("layout", TemplateLayout.standard().toJson()).build());
        return Response.ok(body.toString(), MediaType.APPLICATION_JSON_TYPE).cacheControl(noStore()).build();
    }

    /** The empty template, small, for the editor. */
    @GET
    @Path("/background")
    @RolesAllowed({Roles.INSTITUTION_ADMIN, Roles.ISSUER})
    @Produces("image/jpeg")
    public Response background() {
        Optional<String> institution = callerInstitution();
        if (institution.isEmpty()) {
            return problem(Response.Status.FORBIDDEN);
        }
        return templates.backgroundPreview(institution.get())
                .map(jpeg -> Response.ok(jpeg, "image/jpeg").cacheControl(noStore()).build())
                .orElseGet(() -> problem(Response.Status.NOT_FOUND));
    }

    /** Body: the file itself (PDF, PNG or JPEG), at most 10 MB. */
    @PUT
    @Path("/background")
    @RolesAllowed(Roles.INSTITUTION_ADMIN)
    @Consumes({"application/pdf", "image/png", "image/jpeg", MediaType.APPLICATION_OCTET_STREAM})
    @Produces(MediaType.APPLICATION_JSON)
    public Response upload(InputStream body) throws IOException {
        Optional<String> institution = callerInstitution();
        if (institution.isEmpty()) {
            return problem(Response.Status.FORBIDDEN);
        }
        ValidatedUpload upload;
        try {
            upload = validator.validate(UploadValidator.readBounded(body, UploadLimits.MAX_BYTES), UploadPurpose.TEMPLATE);
        } catch (RejectedUploadException e) {
            return problem(Response.Status.BAD_REQUEST);
        }
        String actor = AuditLog.actorOf(http);
        TemplateRecord saved;
        try {
            saved = templates.replaceBackground(institution.get(), upload, actor);
        } catch (IllegalArgumentException e) {
            return problem(Response.Status.BAD_REQUEST);
        }
        audit.record(AuditEventType.TEMPLATE_CHANGE, AuditOutcome.SUCCESS, actor, "inst:" + institution.get(), http);
        return Response.ok(Map.of("width", saved.width(), "height", saved.height())).cacheControl(noStore()).build();
    }

    @PUT
    @Path("/layout")
    @RolesAllowed(Roles.INSTITUTION_ADMIN)
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response layout(String body) {
        Optional<String> institution = callerInstitution();
        if (institution.isEmpty()) {
            return problem(Response.Status.FORBIDDEN);
        }
        Optional<TemplateLayout> layout = TemplateLayout.parse(body);
        if (layout.isEmpty()) {
            return problem(Response.Status.BAD_REQUEST);
        }
        String actor = AuditLog.actorOf(http);
        if (templates.replaceLayout(institution.get(), layout.get(), actor).isEmpty()) {
            return problem(Response.Status.CONFLICT);           // upload a background first
        }
        audit.record(AuditEventType.TEMPLATE_CHANGE, AuditOutcome.SUCCESS, actor, "inst:" + institution.get(), http);
        return Response.noContent().build();
    }

    /**
     * Body: {"text": {name, title, mention, issuedOn, holderId}} and, from the editor, the layout
     * being edited: {"text": {...}, "layout": {...}}. Answer: a small JPEG.
     */
    @POST
    @Path("/preview")
    @RolesAllowed({Roles.INSTITUTION_ADMIN, Roles.ISSUER})
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces("image/jpeg")
    public Response preview(String body) {
        Optional<String> institution = callerInstitution();
        if (institution.isEmpty()) {
            return problem(Response.Status.FORBIDDEN);
        }
        Optional<JsonObject> json = object(body);
        if (json.isEmpty() || !json.get().containsKey("text")
                || !Set.of("text", "layout").containsAll(json.get().keySet())) {
            return problem(Response.Status.BAD_REQUEST);
        }
        Optional<TemplateLayout> layout = Optional.empty();
        if (json.get().containsKey("layout")) {
            layout = json.get().get("layout") instanceof JsonObject l ? TemplateLayout.from(l) : Optional.empty();
            if (layout.isEmpty()) {
                return problem(Response.Status.BAD_REQUEST);
            }
        }
        Optional<DiplomaText> text = json.get().get("text") instanceof JsonObject t ? text(t) : Optional.empty();
        if (text.isEmpty()) {
            return problem(Response.Status.BAD_REQUEST);
        }
        try {
            final Optional<TemplateLayout> chosen = layout;
            return templates.preview(institution.get(), chosen, text.get())
                    .map(jpeg -> Response.ok(jpeg, "image/jpeg").cacheControl(noStore()).build())
                    .orElseGet(() -> problem(Response.Status.CONFLICT));     // no template yet
        } catch (IllegalArgumentException e) {
            return problem(Response.Status.BAD_REQUEST);                     // too long, unknown character
        }
    }

    /** The text of one diploma, strictly: exactly the five keys, all strings. */
    static Optional<DiplomaText> text(JsonObject t) {
        if (!t.keySet().equals(TEXT_KEYS) || !t.values().stream().allMatch(v -> v instanceof JsonString)) {
            return Optional.empty();
        }
        try {
            return Optional.of(new DiplomaText(t.getString("name"), t.getString("title"),
                    Optional.of(t.getString("mention")), LocalDate.parse(t.getString("issuedOn")),
                    Optional.of(t.getString("holderId"))));
        } catch (IllegalArgumentException | DateTimeParseException e) {
            return Optional.empty();
        }
    }

    private static Optional<JsonObject> object(String body) {
        return StrictJson.object(body, MAX_JSON_CHARS);
    }

    private Optional<String> callerInstitution() {
        Object claims = http == null ? null : http.getAttribute(BearerAuthenticationMechanism.CLAIMS_ATTRIBUTE);
        return claims instanceof AccessClaims c && !c.institution().isEmpty()
                ? Optional.of(c.institution()) : Optional.empty();
    }

    private static CacheControl noStore() {
        CacheControl noStore = new CacheControl();
        noStore.setNoStore(true);
        return noStore;
    }

    private static Response problem(Response.Status status) {
        return AuthorizationFailureMapper.problem(status).build();
    }
}
