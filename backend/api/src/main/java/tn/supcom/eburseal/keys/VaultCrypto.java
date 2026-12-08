package tn.supcom.eburseal.keys;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.util.Arrays;
import java.util.Objects;
import tn.supcom.eburseal.commun.keys.InstitutionKeys;
import tn.supcom.eburseal.commun.keys.InstitutionPurpose;
import tn.supcom.eburseal.commun.keys.KeyStatus;
import tn.supcom.eburseal.commun.keys.PlatformKeys;
import tn.supcom.eburseal.commun.keys.PlatformPurpose;
import tn.supcom.eburseal.commun.keys.VerificationKeys;
import tn.supcom.eburseal.iam.Ed25519Keys;

/**
 * The cryptography of the vault, without database (unit-tested): creating an institution key,
 * opening it for one operation, deriving purpose-bound keys. Secrets are opened for the time of
 * one call and wiped right after.
 */
final class VaultCrypto {

    static final String SEED = "sealed_seed";
    static final String MARK = "sealed_mark_key";
    private static final int MIN_DERIVED = 16;
    private static final int MAX_DERIVED = 64;
    /** Ed25519 PKCS#8 encoding: 16-byte header, then the 32-byte seed. */
    private static final int PKCS8_HEADER = 16;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final KeySealer sealer;
    private final byte[] platformRoot;

    VaultCrypto(byte[] master) {
        if (master.length != 32) {
            throw new IllegalArgumentException("the master key has 32 bytes");
        }
        try {
            byte[] kek = Hkdf.hmac(master, "eburseal-kek-v1".getBytes(StandardCharsets.US_ASCII));
            this.sealer = new KeySealer(kek);
            Arrays.fill(kek, (byte) 0);
            this.platformRoot = Hkdf.hmac(master, "eburseal-platform-v1".getBytes(StandardCharsets.US_ASCII));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA256 unavailable", e);
        }
    }

    /** A new key for {@code institution}: Ed25519 pair and mark key, both sealed. */
    InstitutionKeyRecord create(String kid, String institution) {
        byte[] seed = null;
        byte[] mark = new byte[KeySealer.SECRET];
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("Ed25519");
            generator.initialize(255, RANDOM);
            KeyPair pair = generator.generateKeyPair();
            byte[] pkcs8 = pair.getPrivate().getEncoded();
            seed = Arrays.copyOfRange(pkcs8, PKCS8_HEADER, PKCS8_HEADER + KeySealer.SECRET);
            Arrays.fill(pkcs8, (byte) 0);
            byte[] publicRaw = Ed25519Keys.rawPublic(pair.getPublic());
            checkPair(Ed25519Keys.privateFromSeed(seed), Ed25519Keys.publicFromRaw(publicRaw));
            RANDOM.nextBytes(mark);
            return new InstitutionKeyRecord(kid, institution, publicRaw,
                    sealer.seal(seed, KeySealer.context(kid, institution, SEED)),
                    sealer.seal(mark, KeySealer.context(kid, institution, MARK)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Ed25519 unavailable", e);
        } finally {
            if (seed != null) {
                Arrays.fill(seed, (byte) 0);
            }
            Arrays.fill(mark, (byte) 0);
        }
    }

    InstitutionKeys signing(InstitutionKeyRecord key) {
        return new InstitutionKeys() {
            @Override
            public String institution() {
                return key.institutionId();
            }

            @Override
            public String kid() {
                return key.kid();
            }

            @Override
            public byte[] sign(byte[] message) throws GeneralSecurityException {
                Objects.requireNonNull(message, "message");
                byte[] seed = sealer.open(key.sealedSeed(), KeySealer.context(key.kid(), key.institutionId(), SEED));
                try {
                    Signature signer = Signature.getInstance("Ed25519");
                    signer.initSign(Ed25519Keys.privateFromSeed(seed));
                    signer.update(message);
                    return signer.sign();
                } finally {
                    Arrays.fill(seed, (byte) 0);
                }
            }

            @Override
            public byte[] derive(InstitutionPurpose purpose, int length) {
                return deriveFor(key, purpose, length);
            }

            @Override
            public String toString() {
                return "InstitutionKeys[" + key.kid() + "]";   // never any key material
            }
        };
    }

    VerificationKeys verification(InstitutionKeyRecord key, KeyStatus status) {
        PublicKey publicKey;
        try {
            publicKey = Ed25519Keys.publicFromRaw(key.publicKey());
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("stored public key is not Ed25519");
        }
        return new VerificationKeys() {
            @Override
            public String institution() {
                return key.institutionId();
            }

            @Override
            public String kid() {
                return key.kid();
            }

            @Override
            public KeyStatus status() {
                return status;
            }

            @Override
            public PublicKey publicKey() {
                return publicKey;
            }

            @Override
            public byte[] derive(InstitutionPurpose purpose, int length) {
                return deriveFor(key, purpose, length);
            }

            @Override
            public String toString() {
                return "VerificationKeys[" + key.kid() + ", " + status + "]";
            }
        };
    }

    PlatformKeys platform() {
        return (purpose, length) -> {
            Objects.requireNonNull(purpose, "purpose");
            checkLength(length);
            return Hkdf.derive(platformRoot, null,
                    ("eburseal-v1|platform|" + purpose.name()).getBytes(StandardCharsets.UTF_8), length);
        };
    }

    private byte[] deriveFor(InstitutionKeyRecord key, InstitutionPurpose purpose, int length) {
        Objects.requireNonNull(purpose, "purpose");
        checkLength(length);
        byte[] mark = sealer.open(key.sealedMarkKey(), KeySealer.context(key.kid(), key.institutionId(), MARK));
        try {
            byte[] info = ("eburseal-v1|" + purpose.name() + "|" + key.institutionId() + "|" + key.kid())
                    .getBytes(StandardCharsets.UTF_8);
            return Hkdf.derive(mark, null, info, length);
        } finally {
            Arrays.fill(mark, (byte) 0);
        }
    }

    private static void checkLength(int length) {
        if (length < MIN_DERIVED || length > MAX_DERIVED) {
            throw new IllegalArgumentException("derived keys have 16 to 64 bytes");
        }
    }

    private static void checkPair(PrivateKey privateKey, PublicKey publicKey) throws GeneralSecurityException {
        byte[] probe = "eburseal-key-check".getBytes(StandardCharsets.US_ASCII);
        Signature signer = Signature.getInstance("Ed25519");
        signer.initSign(privateKey);
        signer.update(probe);
        Signature verifier = Signature.getInstance("Ed25519");
        verifier.initVerify(publicKey);
        verifier.update(probe);
        if (!verifier.verify(signer.sign())) {
            throw new IllegalStateException("generated key pair is inconsistent");
        }
    }
}
