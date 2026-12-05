/**
 * Task 13: the keys of each institution, sealed in PostgreSQL, behind the interfaces of
 * {@code commun.keys} (Step 0).
 *
 * <p>Hierarchy: one root secret, {@code eburseal.keys.master} (32 bytes, Elytron encrypted
 * expression, never in the database), gives by HMAC two independent keys:
 * <ul>
 *   <li>the key-encryption key: seals, with AES-256-GCM, each institution's Ed25519 seed and
 *       mark key in table {@code institution_key};</li>
 *   <li>the platform root: derives the platform keys (placement, sync pattern, seal
 *       encryption).</li>
 * </ul>
 * Every key given to the engine is derived for ONE purpose by HKDF (RFC 5869); private and
 * root keys never leave this package.
 */
package tn.supcom.eburseal.keys;
