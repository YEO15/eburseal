package tn.supcom.eburseal.moteur;

import tn.supcom.eburseal.commun.IssuedDiploma;
import tn.supcom.eburseal.commun.keys.InstitutionKeys;
import tn.supcom.eburseal.commun.keys.KeyLookup;

/**
 * The DCT 8x8 dissimulation engine (tasks 1 to 6): hides three disjoint layers in a page
 * and reads them back. Implementations receive their {@code PlatformKeys} at construction.
 *
 * <p>Contract for every implementation:
 * <ul>
 *   <li>pure computation: no file, network or database access, no logging of image content;</li>
 *   <li>stateless and thread-safe: one instance serves concurrent requests;</li>
 *   <li>interruptible: long loops check {@code Thread.interrupted()} and stop with an
 *       {@code InterruptedException}, so the bounded executor (task 27) can enforce its
 *       time limit;</li>
 *   <li>fail-closed: a damaged or foreign picture gives {@link Extraction#unreadable()} or
 *       ABSENT marks, never an exception that could leak details, never a guessed seal.</li>
 * </ul>
 */
public interface DissimulationEngine {

    /**
     * Hides the three layers in {@code page}:
     * <ol>
     *   <li>watermark, with {@code keys.derive(WATERMARK, ...)};</li>
     *   <li>seal: the signed {@code diploma}, encrypted, with an error-correcting code;</li>
     *   <li>fingerprint: {@code copyId}, with {@code keys.derive(FINGERPRINT, ...)}.</li>
     * </ol>
     * The seal also carries the ink profile of {@code nameZone} ({@link NameZoneCheck}), so a name
     * replaced on the page is detected at verification; the name itself is never stored.
     *
     * @param diploma already signed by the institution (crypto module), for {@code keys.kid()}
     * @param copyId  64-bit fingerprint of this copy, 16 lowercase hex characters (API contract v4);
     *                the caller records to whom it is given
     * @param nameZone where the holder's name is printed (the whole line it may take)
     * @throws IllegalArgumentException if {@code diploma} does not belong to {@code keys}
     */
    SealedDocument seal(DocumentImage page, IssuedDiploma diploma, String copyId,
                        InstitutionKeys keys, NameZone nameZone) throws InterruptedException;

    /**
     * Re-aligns {@code photo}, reads the seal, then looks up the keys of the kid it names to
     * read the watermark and the fingerprint. Decides nothing: see {@link VerdictPolicy}.
     */
    Extraction extract(DocumentImage photo, KeyLookup keys) throws InterruptedException;
}
