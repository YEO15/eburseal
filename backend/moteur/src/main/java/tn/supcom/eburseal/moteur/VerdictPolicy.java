package tn.supcom.eburseal.moteur;

import tn.supcom.eburseal.commun.DiplomaStatus;
import tn.supcom.eburseal.commun.Verdict;

/**
 * Final decision (task 7, SR-DIM-05), separate from the engine so that it can be tested
 * exhaustively on a truth table. AUTHENTIC only if the picture was aligned AND the seal's
 * signature is valid AND the watermark is PRESENT AND the diploma is ACTIVE in the registry.
 */
public interface VerdictPolicy {

    /**
     * @param extraction what the engine read
     * @param signature  verdict of the seal's signature (crypto module's DiplomaVerifier);
     *                   UNDETERMINED when there was no seal to check
     * @param status     registry status of the diploma named in the seal
     */
    Verdict decide(Extraction extraction, Verdict signature, DiplomaStatus status);
}
