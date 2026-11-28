package tn.supcom.eburseal.iam;

import java.math.BigInteger;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.interfaces.EdECPublicKey;
import java.security.spec.EdECPoint;
import java.security.spec.EdECPrivateKeySpec;
import java.security.spec.EdECPublicKeySpec;
import java.security.spec.NamedParameterSpec;

/** Conversions between raw 32-byte Ed25519 keys (RFC 8032) and JCA keys. */
public final class Ed25519Keys {

    private static final int KEY_BYTES = 32;

    private Ed25519Keys() {
    }

    /** Private key from its 32-byte seed. */
    public static PrivateKey privateFromSeed(byte[] seed) throws GeneralSecurityException {
        if (seed == null || seed.length != KEY_BYTES) {
            throw new GeneralSecurityException("Ed25519 seed must be 32 bytes");
        }
        return KeyFactory.getInstance("Ed25519")
                .generatePrivate(new EdECPrivateKeySpec(NamedParameterSpec.ED25519, seed.clone()));
    }

    /** Public key from its 32-byte encoding (little-endian y, top bit = sign of x). */
    public static PublicKey publicFromRaw(byte[] raw) throws GeneralSecurityException {
        if (raw == null || raw.length != KEY_BYTES) {
            throw new GeneralSecurityException("Ed25519 public key must be 32 bytes");
        }
        byte[] bigEndian = new byte[KEY_BYTES];
        for (int i = 0; i < KEY_BYTES; i++) {
            bigEndian[i] = raw[KEY_BYTES - 1 - i];
        }
        boolean xOdd = (bigEndian[0] & 0x80) != 0;
        bigEndian[0] &= 0x7F;
        EdECPoint point = new EdECPoint(xOdd, new BigInteger(1, bigEndian));
        return KeyFactory.getInstance("Ed25519")
                .generatePublic(new EdECPublicKeySpec(NamedParameterSpec.ED25519, point));
    }

    /** 32-byte encoding of a public key (inverse of {@link #publicFromRaw}). */
    public static byte[] rawPublic(PublicKey key) throws GeneralSecurityException {
        if (!(key instanceof EdECPublicKey ed)) {
            throw new GeneralSecurityException("not an Ed25519 public key");
        }
        EdECPoint point = ed.getPoint();
        byte[] y = point.getY().toByteArray();
        byte[] out = new byte[KEY_BYTES];
        for (int i = 0; i < y.length && i < KEY_BYTES; i++) {
            out[i] = y[y.length - 1 - i];
        }
        if (point.isXOdd()) {
            out[KEY_BYTES - 1] |= (byte) 0x80;
        }
        return out;
    }
}
