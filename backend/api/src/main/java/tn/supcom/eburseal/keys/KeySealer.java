package tn.supcom.eburseal.keys;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Seals a 32-byte secret with AES-256-GCM: nonce (12, random) || ciphertext (32) || tag (16).
 * The associated data names the key, the institution and the column: a sealed value copied
 * to another row or column no longer opens (the tag check fails).
 */
final class KeySealer {

    static final int SECRET = 32;
    static final int SEALED = 12 + SECRET + 16;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final SecretKeySpec kek;

    KeySealer(byte[] kek) {
        if (kek.length != 32) {
            throw new IllegalArgumentException("the key-encryption key has 32 bytes");
        }
        this.kek = new SecretKeySpec(kek, "AES");
    }

    static byte[] context(String kid, String institution, String column) {
        return ("eburseal-key-v1|" + kid + "|" + institution + "|" + column).getBytes(StandardCharsets.UTF_8);
    }

    byte[] seal(byte[] secret, byte[] context) {
        if (secret.length != SECRET) {
            throw new IllegalArgumentException("a sealed secret has 32 bytes");
        }
        byte[] nonce = new byte[12];
        RANDOM.nextBytes(nonce);
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, kek, new GCMParameterSpec(128, nonce));
            cipher.updateAAD(context);
            byte[] body = cipher.doFinal(secret);
            byte[] out = Arrays.copyOf(nonce, 12 + body.length);
            System.arraycopy(body, 0, out, 12, body.length);
            return out;
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("AES-GCM unavailable", e);
        }
    }

    /** The secret, or an exception if the value was altered, moved, or sealed with another key. */
    byte[] open(byte[] sealed, byte[] context) {
        if (sealed == null || sealed.length != SEALED) {
            throw new IllegalStateException("sealed key has a wrong size");
        }
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, kek, new GCMParameterSpec(128, sealed, 0, 12));
            cipher.updateAAD(context);
            return cipher.doFinal(sealed, 12, sealed.length - 12);
        } catch (GeneralSecurityException e) {
            // AEADBadTagException: tampered row, value moved, or wrong master key. Never ignored.
            throw new IllegalStateException("sealed key cannot be opened (altered, moved, or other master key)");
        }
    }
}
