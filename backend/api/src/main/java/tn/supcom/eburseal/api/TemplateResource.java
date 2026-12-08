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
import tn.supcom.eburseal.audit.AuditLog;
import tn.supcom.eburseal.iam.AccessClaims;
import tn.supcom.eburseal.imaging.BoundedImaging;
import tn.supcom.eburseal.security.AuthorizationFailureMapper;
import tn.supcom.eburseal.security.BearerAuthenticationMechanism;
import tn.supcom.eburseal.security.Roles;
import tn.supcom.eburseal.template.DiplomaComposer;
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

    /** Task 27: every image step (drawing a PDF, filling in a page) is bounded in number and time. */
    @Inject
    BoundedImaging imaging;

    @Inject
    DiplomaComposer composer;

    private final UploadValidator validator = new UploadValidator();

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
        Optional<TemplateService.Loaded> template = templates.load(institution.get());
        if (template.isEmpty()) {
            return problem(Response.Status.NOT_FOUND);
        }
        byte[] jpeg = imaging.run(() -> TemplateService.backgroundPreview(template.get()));
        return Response.ok(jpeg, "image/jpeg").cacheControl(noStore()).build();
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
        final ValidatedUpload validated = upload;
        // Drawing a PDF at 300 dpi is the heaviest step: bounded (503 when busy, 400 if too long).
        TemplateService.Prepared background = imaging.run(() -> TemplateService.prepare(validated));
        String actor = AuditLog.actorOf(http);
        TemplateRecord saved;
        try {
            saved = templates.replaceBackground(institution.get(), background, actor, http);
        } catch (IllegalArgumentException e) {
            return problem(Response.Status.BAD_REQUEST);
        }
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
        if (templates.replaceLayout(institution.get(), layout.get(), actor, http).isEmpty()) {
            return problem(Response.Status.CONFLICT);           // upload a background first
        }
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
        Optional<TemplateService.Loaded> template = templates.load(institution.get());
        if (template.isEmpty()) {
            return problem(Response.Status.CONFLICT);                        // no template yet
        }
        final Optional<TemplateLayout> chosen = layout;
        final DiplomaText filled = text.get();
        // A text the font cannot draw or too long: IllegalArgumentException, answered 400 (REFUSED).
        byte[] jpeg = imaging.run(() -> TemplateService.preview(composer, template.get(), chosen, filled));
        return Response.ok(jpeg, "image/jpeg").cacheControl(noStore()).build();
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
