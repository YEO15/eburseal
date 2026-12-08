package tn.supcom.eburseal.api;

import jakarta.annotation.security.PermitAll;
import jakarta.inject.Inject;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.FormParam;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.EntityPart;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import tn.supcom.eburseal.audit.AuditEventType;
import tn.supcom.eburseal.audit.AuditLog;
import tn.supcom.eburseal.audit.AuditOutcome;
import tn.supcom.eburseal.commun.DiplomaStatus;
import tn.supcom.eburseal.commun.IssuedDiploma;
import tn.supcom.eburseal.commun.Verdict;
import tn.supcom.eburseal.commun.keys.KeyLookup;
import tn.supcom.eburseal.commun.keys.VerificationKeys;
import tn.supcom.eburseal.crypto.DiplomaVerifier;
import tn.supcom.eburseal.imaging.BoundedImaging;
import tn.supcom.eburseal.keys.KeyVault;
import tn.supcom.eburseal.moteur.DissimulationEngine;
import tn.supcom.eburseal.moteur.DocumentImage;
import tn.supcom.eburseal.moteur.Extraction;
import tn.supcom.eburseal.moteur.FailClosedVerdictPolicy;
import tn.supcom.eburseal.moteur.PdfRasterizer;
import tn.supcom.eburseal.moteur.VerdictPolicy;
import tn.supcom.eburseal.persistence.DiplomaAccess;
import tn.supcom.eburseal.persistence.DiplomaRecord;
import tn.supcom.eburseal.persistence.DiplomaRepository;
import tn.supcom.eburseal.persistence.InstitutionRecord;
import tn.supcom.eburseal.security.AuthorizationFailureMapper;
import tn.supcom.eburseal.upload.RejectedUploadException;
import tn.supcom.eburseal.upload.UploadLimits;
import tn.supcom.eburseal.upload.UploadPurpose;
import tn.supcom.eburseal.upload.UploadValidator;
import tn.supcom.eburseal.upload.ValidatedUpload;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Public diploma verification (recruiters, universities): no account needed.
 *
 * <ul>
 *   <li>JSON body (phase 1): a diploma as data; the answer is the verdict only.</li>
 *   <li>multipart/form-data, part "file" (task 10, contract v5.2 section 6): a photo, a scan or
 *       the received PDF. The engine reads the seal and the marks, the signature is checked with
 *       the vault keys, the registry gives the state, and {@link FailClosedVerdictPolicy} decides.</li>
 * </ul>
 * C2: the input is read strictly (JsonBodies, UploadValidator); anything malformed is a generic 400.
 * C1: each verification is audited (best effort: a public check never fails because of the log).
 * Never in an answer: the holder, the copy (SR-DIM-08), a score or a correlation (SR-DIM-09).
 */
@Path("/verify")
@PermitAll
public class VerifyResource {

    private static final VerdictPolicy POLICY = new FailClosedVerdictPolicy();

    @Inject
    DiplomaKeys keys;

    @Inject
    KeyVault vault;

    @Inject
    AuditLog audit;

    @Inject
    Engine engine;

    @Inject
    BoundedImaging imaging;

    @Inject
    DiplomaRepository repository;

    @PersistenceContext(unitName = "eburseal")
    EntityManager em;

    @Context
    HttpServletRequest http;

    private final UploadValidator validator = new UploadValidator();

    @POST
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response verify(String body) {
        Optional<IssuedDiploma> diploma = JsonBodies.diploma(body);
        if (diploma.isEmpty()) {
            return AuthorizationFailureMapper.problem(Response.Status.BAD_REQUEST).build();
        }
        Map<String, String> answer = answer(diploma.get());
        record(answer.get("verdict"), diploma.get().diplomaId());
        return Response.ok(answer).build();
    }

    /**
     * Task 10: verifies a JPEG, PNG or PDF (at most 10 MB). The heavy part (drawing the PDF,
     * reading the blocks) runs in BoundedImaging: 503 when busy, 400 if refused or too long.
     */
    @POST
    @Consumes(MediaType.MULTIPART_FORM_DATA)
    @Produces(MediaType.APPLICATION_JSON)
    public Response verifyFile(@FormParam("file") EntityPart file) throws IOException {
        if (file == null) {
            return AuthorizationFailureMapper.problem(Response.Status.BAD_REQUEST).build();
        }
        ValidatedUpload upload;
        try {
            upload = validator.validate(UploadValidator.readBounded(file.getContent(), UploadLimits.MAX_BYTES),
                    UploadPurpose.VERIFY);
        } catch (RejectedUploadException e) {
            return AuthorizationFailureMapper.problem(Response.Status.BAD_REQUEST).build();
        }
        DissimulationEngine dct = engine.get();
        KeyLookup lookup = vault.lookup();
        Extraction read = imaging.run(() -> dct.extract(picture(upload), lookup));

        Optional<IssuedDiploma> sealed = read.seal();
        Optional<DiplomaRecord> stored = sealed.flatMap(d -> DiplomaAccess.parseId(d.diplomaId()))
                .flatMap(repository::find);
        Verdict signature = sealed.map(d -> verifierFor(d.kid()).verify(d)).orElse(Verdict.UNDETERMINED);
        Verdict verdict = POLICY.decide(read, signature, status(sealed, stored));

        record(verdict.name(), sealed.map(IssuedDiploma::diplomaId).orElse(null));
        return Response.ok(fileAnswer(verdict, stored.orElse(null), institutionName(stored)))
                .header("Cache-Control", "no-store").build();
    }

    /** The verdict only (package-private for unit tests). A missing diploma stays UNDETERMINED. */
    Map<String, String> answer(IssuedDiploma diploma) {
        String kid = diploma == null ? null : diploma.kid();
        return Map.of("verdict", verifierFor(kid).verify(diploma).name());
    }

    /** The uploaded file as a page: a picture as it is, a PDF drawn at 300 dpi (its first and only page). */
    static DocumentImage picture(ValidatedUpload upload) throws IOException, InterruptedException {
        return switch (upload) {
            case ValidatedUpload.Image image -> new DocumentImage(image.pixels());
            case ValidatedUpload.Pdf pdf -> PdfRasterizer.firstPage(pdf.content());
        };
    }

    /**
     * The registry state of the sealed diploma. ACTIVE or REVOKED only if the registry holds
     * EXACTLY the diploma of the seal; anything else (no seal, unknown id, different content)
     * is UNKNOWN, so never AUTHENTIC.
     */
    static DiplomaStatus status(Optional<IssuedDiploma> sealed, Optional<DiplomaRecord> stored) {
        if (sealed.isEmpty() || stored.isEmpty() || !stored.get().toDiploma().equals(sealed.get())) {
            return DiplomaStatus.UNKNOWN;
        }
        return stored.get().revoked() ? DiplomaStatus.REVOKED : DiplomaStatus.ACTIVE;
    }

    /**
     * The answer of contract v5.2 section 6. The diploma (institution, title, year, issue date)
     * only for AUTHENTIC or REVOKED: what the registry already shows, never the holder or the copy.
     * revokedAt only for REVOKED (task 11).
     */
    static Map<String, Object> fileAnswer(Verdict verdict, DiplomaRecord stored, String institutionName) {
        Map<String, Object> answer = new LinkedHashMap<>();
        answer.put("verdict", verdict.name());
        if (stored != null && (verdict == Verdict.AUTHENTIC || verdict == Verdict.REVOKED)) {
            IssuedDiploma diploma = stored.toDiploma();
            answer.put("diploma", Map.of(
                    "institution", institutionName,
                    "title", diploma.title(),
                    "year", diploma.year(),
                    "issuedAt", stored.issuedAt().toString()));
        }
        if (stored != null && verdict == Verdict.REVOKED) {
            stored.revokedAt().ifPresent(when -> answer.put("revokedAt", when.toString()));
        }
        return answer;
    }

    /** Display name of the institution, as on the public registry page; its id if unknown. */
    private String institutionName(Optional<DiplomaRecord> stored) {
        if (stored.isEmpty()) {
            return null;
        }
        InstitutionRecord institution = em == null ? null : em.find(InstitutionRecord.class, stored.get().institution());
        return institution != null ? institution.name() : stored.get().institution();
    }

    /**
     * FORGED feeds the fraud detection point; UNDETERMINED is recorded apart (a server fault, or a
     * blurred photo, must not turn honest employers into suspects), with its own, higher threshold.
     */
    private void record(String verdict, String diplomaId) {
        if (audit == null) {
            return;
        }
        AuditEventType type = Verdict.UNDETERMINED.name().equals(verdict)
                ? AuditEventType.DIPLOMA_UNDETERMINED : AuditEventType.DIPLOMA_VERIFIED;
        AuditOutcome outcome = Verdict.AUTHENTIC.name().equals(verdict) ? AuditOutcome.SUCCESS : AuditOutcome.FAILURE;
        audit.tryRecord(type, outcome, AuditLog.actorOf(http), diplomaId, http);
    }

    /**
     * Task 9: diplomas are now signed with the institution keys of the vault (task 13), found by
     * the kid of the diploma, whatever their status (a key RETIRED by a rotation still verifies
     * what it signed). A kid the vault does not know falls back to the phase-1 keys; a kid
     * unknown to both stays UNDETERMINED, never AUTHENTIC. The vault is absent only in the unit
     * tests, which build this resource without CDI.
     */
    private DiplomaVerifier verifierFor(String kid) {
        Optional<VerificationKeys> key = vault == null ? Optional.empty() : vault.lookup().byKid(kid);
        return key.map(k -> new DiplomaVerifier(Map.of(k.kid(),
                        new DiplomaVerifier.TrustedKey(k.institution(), k.publicKey()))))
                .orElseGet(keys::verifier);
    }
}