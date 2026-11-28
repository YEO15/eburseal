package tn.supcom.eburseal.iam;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.util.Arrays;
import java.util.Base64;
import java.util.Objects;

/**
 * PASETO version 4, purpose "public": Ed25519 signature over PAE(header, message, footer,
 * implicit assertion), as specified in the PASETO v4 specification.
 *
 * <p>Why PASETO rather than JWT: the version fixes the algorithm (no "alg" header that an
 * attacker can set to "none" or switch to HMAC), and "local" and "public" tokens can never
 * be confused. Built only on the JDK's native Ed25519; checked against the official test
 * vectors (see PasetoV4PublicTest).
 */
public final class PasetoV4Public {

    static final String HEADER = "v4.public.";
    private static final int SIGNATURE_BYTES = 64;
    /** DoS guard: an access token is a few hundred bytes. */
    public static final int MAX_TOKEN_CHARS = 4096;

    private static final Base64.Encoder B64URL = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder B64URL_DEC = Base64.getUrlDecoder();

    private PasetoV4Public() {
    }

    /** Signs a message; footer and implicit assertion may be empty, never null. */
    public static String sign(byte[] message, byte[] footer, byte[] implicit, PrivateKey key)
            throws GeneralSecurityException {
        Objects.requireNonNull(message, "message");
        Objects.requireNonNull(footer, "footer");
        Objects.requireNonNull(implicit, "implicit");
        byte[] header = HEADER.getBytes(StandardCharsets.US_ASCII);
        Signature ed = Signature.getInstance("Ed25519");
        ed.initSign(key);
        ed.update(pae(header, message, footer, implicit));
        byte[] signature = ed.sign();

        byte[] body = Arrays.copyOf(message, message.length + SIGNATURE_BYTES);
        System.arraycopy(signature, 0, body, message.length, SIGNATURE_BYTES);
        String token = HEADER + B64URL.encodeToString(body);
        return footer.length == 0 ? token : token + "." + B64URL.encodeToString(footer);
    }

    /**
     * Returns the footer without verifying anything. Only use it to pick the key (kid):
     * the footer is authenticated afterwards by {@link #verify}.
     */
    public static byte[] untrustedFooter(String token) throws InvalidTokenException {
        String[] parts = split(token);
        return parts.length == 4 ? decode(parts[3]) : new byte[0];
    }

    /** Verifies the token and returns its message. Throws on any problem (fail-closed). */
    public static byte[] verify(String token, PublicKey key, byte[] implicit) throws InvalidTokenException {
        Objects.requireNonNull(implicit, "implicit");
        String[] parts = split(token);
        byte[] body = decode(parts[2]);
        byte[] footer = parts.length == 4 ? decode(parts[3]) : new byte[0];
        if (body.length < SIGNATURE_BYTES) {
            throw new InvalidTokenException("token too short");
        }
        byte[] message = Arrays.copyOfRange(body, 0, body.length - SIGNATURE_BYTES);
        byte[] signature = Arrays.copyOfRange(body, body.length - SIGNATURE_BYTES, body.length);
        byte[] header = HEADER.getBytes(StandardCharsets.US_ASCII);
        try {
            Signature ed = Signature.getInstance("Ed25519");
            ed.initVerify(key);
            ed.update(pae(header, message, footer, implicit));
            if (!ed.verify(signature)) {
                throw new InvalidTokenException("bad signature");
            }
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new InvalidTokenException("signature check failed");
        }
        return message;
    }

    /** Header check in constant time, then "v4" "public" body [footer]. */
    private static String[] split(String token) throws InvalidTokenException {
        if (token == null || token.length() > MAX_TOKEN_CHARS || token.length() < HEADER.length()) {
            throw new InvalidTokenException("missing or oversized token");
        }
        byte[] prefix = token.substring(0, HEADER.length()).getBytes(StandardCharsets.US_ASCII);
        if (!MessageDigest.isEqual(prefix, HEADER.getBytes(StandardCharsets.US_ASCII))) {
            throw new InvalidTokenException("not a v4.public token");
        }
        String[] parts = token.split("\\.", -1);
        if (parts.length != 3 && parts.length != 4) {
            throw new InvalidTokenException("malformed token");
        }
        return parts;
    }

    /** Strict base64url: no padding, canonical encoding only. */
    private static byte[] decode(String part) throws InvalidTokenException {
        if (part.isEmpty() || part.indexOf('=') >= 0) {
            throw new InvalidTokenException("bad encoding");
        }
        byte[] bytes;
        try {
            bytes = B64URL_DEC.decode(part);
        } catch (IllegalArgumentException e) {
            throw new InvalidTokenException("bad encoding");
        }
        if (!B64URL.encodeToString(bytes).equals(part)) {
            throw new InvalidTokenException("non-canonical encoding");
        }
        return bytes;
    }

    /** Pre-Authentication Encoding: count and lengths as little-endian 64-bit, top bit cleared. */
    static byte[] pae(byte[]... pieces) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        le64(out, pieces.length);
        for (byte[] piece : pieces) {
            le64(out, piece.length);
            out.writeBytes(piece);
        }
        return out.toByteArray();
    }

    private static void le64(ByteArrayOutputStream out, long n) {
        for (int i = 0; i < 8; i++) {
            if (i == 7) {
                n &= 127;
            }
            out.write((int) (n & 255));
            n >>>= 8;
        }
    }
}
