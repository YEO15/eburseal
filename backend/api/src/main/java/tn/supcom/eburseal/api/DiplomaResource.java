package tn.supcom.eburseal.api;

import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.persistence.PersistenceException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import tn.supcom.eburseal.audit.AuditEventType;
import tn.supcom.eburseal.audit.AuditLog;
import tn.supcom.eburseal.audit.AuditOutcome;
import tn.supcom.eburseal.commun.IssueRequest;
import tn.supcom.eburseal.commun.IssuedDiploma;
import tn.supcom.eburseal.commun.keys.InstitutionKeys;
import tn.supcom.eburseal.crypto.DiplomaIssuer;
import tn.supcom.eburseal.crypto.HolderRefs;
import tn.supcom.eburseal.iam.AccessClaims;
import tn.supcom.eburseal.imaging.BoundedImaging;
import tn.supcom.eburseal.keys.KeyVault;
import tn.supcom.eburseal.moteur.DiplomaPdf;
import tn.supcom.eburseal.moteur.DocumentImage;
import tn.supcom.eburseal.moteur.NameZone;
import tn.supcom.eburseal.moteur.SealedDocument;
import tn.supcom.eburseal.persistence.CopyRecord;
import tn.supcom.eburseal.persistence.DiplomaAccess;
import tn.supcom.eburseal.persistence.DiplomaQuery;
import tn.supcom.eburseal.persistence.DiplomaRecord;
import tn.supcom.eburseal.persistence.DiplomaRepository;
import tn.supcom.eburseal.qr.VerificationQr;
import tn.supcom.eburseal.security.AuthorizationFailureMapper;
import tn.supcom.eburseal.security.BearerAuthenticationMechanism;
import tn.supcom.eburseal.security.Roles;
import tn.supcom.eburseal.template.DiplomaComposer;
import tn.supcom.eburseal.template.DiplomaText;
import tn.supcom.eburseal.template.TemplateService;

import java.awt.image.BufferedImage;
import java.net.URI;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** Diplomas of an institution: reserved to its authenticated staff (ISSUER). */
@Path("/diplomas")
@RolesAllowed(Roles.ISSUER)
public class DiplomaResource {

    /** Media type of the sealed diploma (contract v5, section 1). */
    static final String PDF = "application/pdf";

    private static final SecureRandom RANDOM = new SecureRandom();

    @Inject
    KeyVault vault;

    @Inject
    Engine engine;

    @Inject
    TemplateService templates;

    @Inject
    DiplomaComposer composer;

    @Inject
    VerificationQr qr;

    @Inject
    BoundedImaging imaging;

    @Inject
    DiplomaRepository repository;

    @Inject
    AuditLog audit;

    @Context
    HttpServletRequest http;

    /**
     * Task 9 (contract v5.2, section 1): issues one diploma and returns it sealed, as a PDF.
     *
     * <ol>
     *   <li>Strict body (C2): any malformed or refused field is a generic 400.</li>
     *   <li>A2: the institution comes from the verified token, never from the body; its ACTIVE
     *       key comes from the vault (unknown or suspended institution: 403).</li>
     *   <li>The student number becomes holderRef (HMAC with a platform key) and is then forgotten;
     *       the name is only drawn on the page: neither is stored, logged or signed.</li>
     *   <li>Same holder, title and year already issued here (not revoked): 409 with its Diploma-Id.
     *       No template yet: 409 without it.</li>
     *   <li>Image work in ONE bounded job (task 27): template, QR code, then the seal (the QR code
     *       first, or it would erase the marks under it), then the PDF.</li>
     *   <li>B2 + C1: the diploma, its first copy and the audit entry are stored in one transaction
     *       BEFORE the PDF is handed out; if any of them fails, nothing is returned.</li>
     * </ol>
     */
    @POST
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces({PDF, "application/problem+json"})
    public Response issue(String body) throws GeneralSecurityException {
        Optional<JsonBodies.Issuance> request = JsonBodies.issuance(body);
        if (request.isEmpty()) {
            return AuthorizationFailureMapper.problem(Response.Status.BAD_REQUEST).build();
        }
        String institution = callerInstitution();
        if (institution == null) {
            audit.tryRecord(AuditEventType.DIPLOMA_ISSUED, AuditOutcome.DENIED, AuditLog.actorOf(http), null, http);
            return AuthorizationFailureMapper.problem(Response.Status.FORBIDDEN).build();
        }
        Optional<InstitutionKeys> keys = vault.activeFor(institution);
        if (keys.isEmpty()) {
            if (vault.activeKid(institution).isEmpty()) {
                // No digital seal yet: 409 without Diploma-Id, like a missing template (task 16:
                // the platform administrator creates it).
                return AuthorizationFailureMapper.problem(Response.Status.CONFLICT).build();
            }
            // A key exists but the institution is suspended: it may no longer issue.
            audit.tryRecord(AuditEventType.DIPLOMA_ISSUED, AuditOutcome.DENIED, AuditLog.actorOf(http), null, http);
            return AuthorizationFailureMapper.problem(Response.Status.FORBIDDEN).build();
        }
        JsonBodies.Issuance r = request.get();
        DiplomaText text;
        IssueRequest signed;
        try {
            text = new DiplomaText(r.name(), r.title(), r.mention(), r.issuedOn(), Optional.of(r.holderId()));
            String number = text.holderId().orElseThrow(() -> new IllegalArgumentException("holderId"));
            signed = new IssueRequest(HolderRefs.of(vault.platform(), institution, number), text.title(), r.year());
        } catch (IllegalArgumentException e) {
            return AuthorizationFailureMapper.problem(Response.Status.BAD_REQUEST).build();
        }
        Optional<UUID> existing = repository.findActiveDuplicate(institution, signed.holderRef(), signed.title(),
                signed.year());
        if (existing.isPresent()) {
            return duplicate(existing.get());
        }
        Optional<TemplateService.Loaded> template = templates.load(institution);
        if (template.isEmpty()) {
            return AuthorizationFailureMapper.problem(Response.Status.CONFLICT).build();
        }

        IssuedDiploma diploma = DiplomaIssuer.issue(keys.get(), signed);
        UUID id = UUID.fromString(diploma.diplomaId());
        String copyId = newCopyId();
        byte[] pdf = imaging.run(() -> {
            BufferedImage page = TemplateService.page(composer, template.get(), text);
            DiplomaComposer.NameLine line = composer.nameLine(template.get().layout(), page.getWidth(), page.getHeight());
            BufferedImage stamped = qr.stamp(page, id).image();
            SealedDocument sealed = engine.get().seal(new DocumentImage(stamped), diploma, copyId, keys.get(),
                    new NameZone(line.x(), line.y(), line.width(), line.height()));
            return DiplomaPdf.of(sealed.image());
        });

        Instant now = Instant.now();
        try {
            repository.saveIssued(DiplomaRecord.of(diploma, now), CopyRecord.of(copyId, id, now),
                    AuditLog.actorOf(http), http);
        } catch (PersistenceException e) {
            // Two identical requests at the same time: the database refused the second one
            // (diploma_one_per_holder_idx). Answer it as the duplicate it is; anything else propagates.
            Optional<UUID> raced = repository.findActiveDuplicate(institution, signed.holderRef(), signed.title(),
                    signed.year());
            if (raced.isPresent()) {
                return duplicate(raced.get());
            }
            throw e;
        }
        return Response.created(URI.create("diplomas/" + id)).type(PDF).entity(pdf)
                .header("Diploma-Id", id.toString())
                .header("Copy-Id", copyId)
                .build();
    }

    /**
     * Task 26 (contract v5.2, section 3): the diplomas of the caller's institution, newest first.
     * ISSUER and INSTITUTION_ADMIN (read only: copies, read and revocation stay ISSUER only).
     *
     * <ul>
     *   <li>the institution comes from the token, never from the request: no parameter can reach
     *       another institution's diplomas (anti-IDOR);</li>
     *   <li>page, size (1 to 100), state (valid or revoked) and q (1 to 64 characters) are read
     *       strictly: anything else is a generic 400;</li>
     *   <li>q is matched against the title, the student number (through its holderRef: the number
     *       itself is never stored nor logged) and the reference (beginning of the id);</li>
     *   <li>never the holder: the items carry no holderRef, kid nor signature; not cached.</li>
     * </ul>
     */
    @GET
    @RolesAllowed({Roles.ISSUER, Roles.INSTITUTION_ADMIN})
    @Produces(MediaType.APPLICATION_JSON)
    public Response list(@QueryParam("page") String page, @QueryParam("size") String size,
                         @QueryParam("state") String state, @QueryParam("q") String q) throws GeneralSecurityException {
        String institution = callerInstitution();
        if (institution == null) {
            audit.tryRecord(AuditEventType.DIPLOMA_READ, AuditOutcome.DENIED, AuditLog.actorOf(http), null, http);
            return AuthorizationFailureMapper.problem(Response.Status.FORBIDDEN).build();
        }
        Optional<DiplomaQuery> query = DiplomaQuery.parse(page, size, state, q);
        if (query.isEmpty()) {
            return AuthorizationFailureMapper.problem(Response.Status.BAD_REQUEST).build();
        }
        Optional<String> holderRef = query.get().q() == null ? Optional.empty() : holderRef(institution, query.get().q());
        DiplomaRepository.Page found = repository.list(institution, query.get(), holderRef);
        audit.tryRecord(AuditEventType.DIPLOMA_READ, AuditOutcome.SUCCESS, AuditLog.actorOf(http), null, http);
        return Response.ok(listAnswer(query.get(), found)).header("Cache-Control", "no-store").build();
    }

    /** The answer of contract v5.2 section 3 (package-private for unit tests). */
    static Map<String, Object> listAnswer(DiplomaQuery query, DiplomaRepository.Page found) {
        List<Map<String, Object>> items = found.items().stream().map(row -> {
            IssuedDiploma diploma = row.diploma().toDiploma();
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("diplomaId", diploma.diplomaId());
            item.put("title", diploma.title());
            item.put("year", diploma.year());
            item.put("issuedAt", row.diploma().issuedAt().toString());
            item.put("revokedAt", row.diploma().revokedAt().map(Instant::toString).orElse(null));
            item.put("copies", row.copies());
            return item;
        }).toList();
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("items", items);
        answer.put("page", query.page());
        answer.put("size", query.size());
        answer.put("total", found.total());
        answer.put("counts", Map.of("issued", found.issued(), "valid", found.issued() - found.revoked(),
                "revoked", found.revoked()));
        return answer;
    }

    /**
     * The holderRef of q read as a student number, normalized exactly as at issuance; empty if q
     * cannot be a student number (then only the title and the reference are searched).
     */
    private Optional<String> holderRef(String institution, String q) throws GeneralSecurityException {
        try {
            return Optional.of(HolderRefs.of(vault.platform(), institution, DiplomaText.normalizeHolder(q)));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    /**
     * B2, anti-IDOR / BOLA: a diploma is readable only by staff of its own institution.
     * Unknown id and another institution's diploma give the SAME 404 (no existence oracle).
     */
    @GET
    @Path("/{id}")
    @Produces(MediaType.APPLICATION_JSON)
    public Response read(@PathParam("id") String rawId) {
        Optional<DiplomaRecord> record = DiplomaAccess.parseId(rawId).flatMap(repository::find);
        if (record.isEmpty() || !DiplomaAccess.canRead(record.get(), callerInstitution())) {
            // C1: unknown id or another institution's diploma (IDOR attempt): both audited,
            // with the id only if it is well-formed (LogHygiene turns anything else to "invalid").
            audit.tryRecord(AuditEventType.DIPLOMA_READ, AuditOutcome.DENIED, AuditLog.actorOf(http), rawId, http);
            return AuthorizationFailureMapper.problem(Response.Status.NOT_FOUND).build();
        }
        audit.record(AuditEventType.DIPLOMA_READ, AuditOutcome.SUCCESS, AuditLog.actorOf(http), rawId, http);
        return Response.ok(Map.of(
                "diploma", record.get().toDiploma(),
                "revoked", record.get().revoked())).build();
    }
        /**
     * Task 11 (contract v5.2, section 5): revokes a diploma of the caller's institution. No body.
     *
     * <ul>
     *   <li>204 when revoked, and 204 again if it already was: idempotent, a retried request is
     *       not an error, and the first date stays;</li>
     *   <li>unknown id and another institution's diploma give the SAME 404 (no existence oracle),
     *       audited DENIED (the intrusion detector sees an issuer trying other ids);</li>
     *   <li>final and dated (revoked_at), enforced by the database whatever the account
     *       (deploy/db/revocation.sql); Envers keeps the history, the audit log says who.</li>
     * </ul>
     */
    @POST
    @Path("/{id}/revocation")
    public Response revoke(@PathParam("id") String rawId) {
        Optional<UUID> id = DiplomaAccess.parseId(rawId);
        String institution = callerInstitution();
        DiplomaRepository.Revocation result = id.isEmpty() || institution == null
                ? DiplomaRepository.Revocation.NOT_FOUND
                : repository.revoke(id.get(), institution, AuditLog.actorOf(http), http);
        if (result == DiplomaRepository.Revocation.NOT_FOUND) {
            audit.tryRecord(AuditEventType.DIPLOMA_REVOKED, AuditOutcome.DENIED, AuditLog.actorOf(http), rawId, http);
            return AuthorizationFailureMapper.problem(Response.Status.NOT_FOUND).build();
        }
        return Response.noContent().build();
    } 
    /** 409 WITH the existing diploma's id: a duplicate, not a missing template (contract v5.1). */
    private static Response duplicate(UUID existing) {
        return AuthorizationFailureMapper.problem(Response.Status.CONFLICT)
                .header("Diploma-Id", existing.toString())
                .build();
    }

    /** Copy-Id: 64 random bits, 16 lowercase hex characters (contract v5, SR-DIM-06). */
    static String newCopyId() {
        byte[] bits = new byte[8];
        RANDOM.nextBytes(bits);
        return HexFormat.of().formatHex(bits);
    }

    /** Institution of the authenticated caller, from the verified token only; null if none. */
    private String callerInstitution() {
        Object claims = http == null ? null : http.getAttribute(BearerAuthenticationMechanism.CLAIMS_ATTRIBUTE);
        return claims instanceof AccessClaims c && !c.institution().isEmpty() ? c.institution() : null;
    }
}