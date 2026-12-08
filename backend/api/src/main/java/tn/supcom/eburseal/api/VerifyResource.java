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
import tn.supcom.eburseal.audit.AuditEventType;
import tn.supcom.eburseal.audit.AuditLog;
import tn.supcom.eburseal.audit.AuditOutcome;
import tn.supcom.eburseal.commun.IssuedDiploma;
import tn.supcom.eburseal.commun.Verdict;
import tn.supcom.eburseal.commun.keys.VerificationKeys;
import tn.supcom.eburseal.crypto.DiplomaVerifier;
import tn.supcom.eburseal.keys.KeyVault;
import tn.supcom.eburseal.security.AuthorizationFailureMapper;

import java.util.Map;
import java.util.Optional;

/**
 * Public diploma verification (recruiters, universities): no account needed.
 * Data minimisation: the answer contains the verdict only, never the diploma data.
 * C2: the body is read strictly by JsonBodies; anything malformed is a generic 400.
 * C1: each verification is audited (best effort: a public check never fails because of the log).
 */
@Path("/verify")
@PermitAll
public class VerifyResource {

    @Inject
    DiplomaKeys keys;

    @Inject
    KeyVault vault;

    @Inject
    AuditLog audit;

    @Context
    HttpServletRequest http;

    @POST
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response verify(String body) {
        Optional<IssuedDiploma> diploma = JsonBodies.diploma(body);
        if (diploma.isEmpty()) {
            return AuthorizationFailureMapper.problem(Response.Status.BAD_REQUEST).build();
        }
        Map<String, String> answer = answer(diploma.get());
        if (audit != null) {
            String verdict = answer.get("verdict");
            // FORGED feeds the fraud detection point; UNDETERMINED is recorded apart (a server
            // fault must not turn honest employers into suspects), with its own, higher threshold.
            AuditEventType type = Verdict.UNDETERMINED.name().equals(verdict)
                    ? AuditEventType.DIPLOMA_UNDETERMINED : AuditEventType.DIPLOMA_VERIFIED;
            AuditOutcome outcome = Verdict.AUTHENTIC.name().equals(verdict) ? AuditOutcome.SUCCESS : AuditOutcome.FAILURE;
            audit.tryRecord(type, outcome, AuditLog.actorOf(http), diploma.get().diplomaId(), http);
        }
        return Response.ok(answer).build();
    }

    /** The verdict only (package-private for unit tests). A missing diploma stays UNDETERMINED. */
    Map<String, String> answer(IssuedDiploma diploma) {
        String kid = diploma == null ? null : diploma.kid();
        return Map.of("verdict", verifierFor(kid).verify(diploma).name());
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