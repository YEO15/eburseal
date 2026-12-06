package tn.supcom.eburseal.moteur;

import tn.supcom.eburseal.commun.keys.PlatformKeys;
import tn.supcom.eburseal.commun.keys.PlatformPurpose;

import javax.crypto.AEADBadTagException;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Optional;

/**
 * Task 3, step 2: encryption of the seal (SR-DIM-03) with AES-256-GCM.
 * Anyone can read the bits hidden in a page; without the platform key they only see noise,
 * so the holder's fingerprint and the title never leave the platform in clear text.
 *
 * <p>Output: nonce (12 bytes) | ciphertext | tag (16 bytes), i.e. {@value #OVERHEAD} bytes more
 * than the plain seal. The key is the platform key SEAL_ENCRYPTION, the same for every
 * institution, because the seal must be opened BEFORE the institution is known.
 * GCM also authenticates: a seal damaged beyond what the error correction could repair, or
 * made up by someone without the key, is refused here, before any parsing.
 */
public final class SealCipher {

    public static final int NONCE_BYTES = 12;
    public static final int TAG_BITS = 128;
    public static final int OVERHEAD = NONCE_BYTES + TAG_BITS / 8;
    /** Bound to the format: a ciphertext made for something else never opens as a seal. */
    private static final byte[] AAD = "eburseal.seal.v1".getBytes(StandardCharsets.US_ASCII);

    private final SecretKey key;
    private final SecureRandom random;

    public SealCipher(PlatformKeys keys, SecureRandom random) {
        byte[] raw = keys.derive(PlatformPurpose.SEAL_ENCRYPTION, 32);
        try {
            this.key = new SecretKeySpec(raw, "AES");   // copies the bytes
        } finally {
            Arrays.fill(raw, (byte) 0);                 // our copy is wiped, as PlatformKeys asks
        }
        this.random = random;
    }

    public byte[] encrypt(byte[] seal) throws GeneralSecurityException {
        byte[] nonce = new byte[NONCE_BYTES];
        random.nextBytes(nonce);                        // fresh for every copy: never reused
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, nonce));
        cipher.updateAAD(AAD);
        byte[] sealed = cipher.doFinal(seal);
        byte[] out = Arrays.copyOf(nonce, NONCE_BYTES + sealed.length);
        System.arraycopy(sealed, 0, out, NONCE_BYTES, sealed.length);
        return out;
    }

    /**
     * Empty if the bytes are too short or do not authenticate (damaged or forged seal).
     * A broken server (no AES, unusable key) is NOT hidden as "no seal": it throws.
     */
    public Optional<byte[]> decrypt(byte[] sealed) throws GeneralSecurityException {
        if (sealed == null || sealed.length < OVERHEAD) {
            return Optional.empty();
        }
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key,
                new GCMParameterSpec(TAG_BITS, sealed, 0, NONCE_BYTES));
        cipher.updateAAD(AAD);
        try {
            return Optional.of(cipher.doFinal(sealed, NONCE_BYTES, sealed.length - NONCE_BYTES));
        } catch (AEADBadTagException e) {
            return Optional.empty();
        }
    }
}