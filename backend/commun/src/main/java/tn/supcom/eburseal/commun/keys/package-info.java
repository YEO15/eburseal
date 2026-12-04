/**
 * Contract between the key store (lot A, tasks 13 and 15) and the dissimulation engine
 * (lot B, tasks 2 to 7). Interfaces only: no implementation lives here.
 *
 * <p>Security rules every implementation must follow:
 * <ul>
 *   <li>no private or secret key ever leaves the key store: callers get operations
 *       ({@code sign}) or purpose-bound derived keys ({@code derive}), never the master keys;</li>
 *   <li>one derived key per purpose (domain separation): a key derived for the watermark can
 *       never be used for the fingerprint or the placement;</li>
 *   <li>the caller wipes derived bytes after use ({@code Arrays.fill(key, (byte) 0)});</li>
 *   <li>fail-closed: an unknown key id gives an empty result, never a default key.</li>
 * </ul>
 */
package tn.supcom.eburseal.commun.keys;
