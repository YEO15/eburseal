package tn.supcom.eburseal.iam;

import org.bouncycastle.crypto.generators.Argon2BytesGenerator;
import org.bouncycastle.crypto.params.Argon2Parameters;

import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Password storage with Argon2id (RFC 9106), encoded in the PHC string format:
 * {@code $argon2id$v=19$m=19456,t=2,p=1$<salt>$<hash>}.
 *
 * <p>Parameters follow the OWASP Password Storage Cheat Sheet minimum for Argon2id
 * (19 MiB of memory, 2 iterations, 1 lane). The memory cost is what makes offline
 * cracking on GPUs expensive.
 *
 * <p>Verification is fail-closed: any malformed or out-of-bounds stored value gives
 * {@code false}, never an exception, and the comparison runs in constant time.
 */
public final class PasswordHasher {

    public static final int MEMORY_KIB = 19_456;
    public static final int ITERATIONS = 2;
    public static final int PARALLELISM = 1;

    private static final int SALT_BYTES = 16;
    private static final int HASH_BYTES = 32;

    /** DoS guard: Argon2 cost does not depend on the length, but parsing and copying does. */
    public static final int MAX_PASSWORD_BYTES = 1024;

    /** Bounds accepted when reading a stored hash: a tampered row must not make us burn 4 GiB. */
    private static final int MAX_MEMORY_KIB = 262_144;
    private static final int MAX_ITERATIONS = 10;
    private static final int MAX_PARALLELISM = 4;

    private static final Pattern PHC = Pattern.compile(
            "\\$argon2id\\$v=19\\$m=(\\d{1,7}),t=(\\d{1,2}),p=(\\d{1,2})"
                    + "\\$([A-Za-z0-9+/]{16,64})\\$([A-Za-z0-9+/]{16,128})");

    private static final Base64.Encoder B64 = Base64.getEncoder().withoutPadding();
    private static final Base64.Decoder B64_DEC = Base64.getDecoder();

    private final SecureRandom random;
    /** Hash of a random secret, used to spend the same time when the account does not exist. */
    private final String dummyHash;

    public PasswordHasher() {
        this(new SecureRandom());
    }

    PasswordHasher(SecureRandom random) {
        this.random = Objects.requireNonNull(random, "random");
        byte[] secret = new byte[32];
        random.nextBytes(secret);
        this.dummyHash = hash(secret);
    }

    /** Hashes a password with a fresh random salt. */
    public String hash(byte[] password) {
        checkLength(password);
        byte[] salt = new byte[SALT_BYTES];
        random.nextBytes(salt);
        byte[] hash = argon2id(password, salt, MEMORY_KIB, ITERATIONS, PARALLELISM, HASH_BYTES, null, null);
        try {
            return "$argon2id$v=19$m=" + MEMORY_KIB + ",t=" + ITERATIONS + ",p=" + PARALLELISM
                    + "$" + B64.encodeToString(salt) + "$" + B64.encodeToString(hash);
        } finally {
            Arrays.fill(hash, (byte) 0);
        }
    }

    /** Checks a password against a stored PHC string. Never throws on bad input: returns false. */
    public boolean verify(byte[] password, String encoded) {
        if (password == null || password.length > MAX_PASSWORD_BYTES || encoded == null) {
            return false;
        }
        Matcher m = PHC.matcher(encoded);
        if (!m.matches()) {
            return false;
        }
        int memory;
        int iterations;
        int parallelism;
        byte[] salt;
        byte[] expected;
        try {
            memory = Integer.parseInt(m.group(1));
            iterations = Integer.parseInt(m.group(2));
            parallelism = Integer.parseInt(m.group(3));
            salt = B64_DEC.decode(m.group(4));
            expected = B64_DEC.decode(m.group(5));
        } catch (IllegalArgumentException e) {
            return false;
        }
        // Canonical encoding only: one stored value per hash (unused trailing bits must be zero).
        if (!B64.encodeToString(salt).equals(m.group(4)) || !B64.encodeToString(expected).equals(m.group(5))) {
            return false;
        }
        if (parallelism < 1 || parallelism > MAX_PARALLELISM
                || iterations < 1 || iterations > MAX_ITERATIONS
                || memory < 8 * parallelism || memory > MAX_MEMORY_KIB
                || salt.length < SALT_BYTES || expected.length < HASH_BYTES) {
            return false;
        }
        byte[] actual = argon2id(password, salt, memory, iterations, parallelism, expected.length, null, null);
        try {
            return MessageDigest.isEqual(actual, expected);   // constant-time comparison
        } finally {
            Arrays.fill(actual, (byte) 0);
        }
    }

    /**
     * Spends the cost of one verification without any account.
     * Called when the login does not exist, so that response time does not reveal
     * which accounts exist (user enumeration).
     */
    public void verifyDummy(byte[] password) {
        verify(password == null ? new byte[0] : password, dummyHash);
    }

    /** True when the stored hash uses weaker parameters than the current ones (rehash at next login). */
    public boolean needsRehash(String encoded) {
        Matcher m = encoded == null ? null : PHC.matcher(encoded);
        if (m == null || !m.matches()) {
            return true;
        }
        return Integer.parseInt(m.group(1)) < MEMORY_KIB
                || Integer.parseInt(m.group(2)) < ITERATIONS;
    }

    private static void checkLength(byte[] password) {
        Objects.requireNonNull(password, "password");
        if (password.length > MAX_PASSWORD_BYTES) {
            throw new IllegalArgumentException("password too long");
        }
    }

    /** Raw Argon2id (RFC 9106). Secret and associated data are optional (used by the RFC test vector). */
    static byte[] argon2id(byte[] password, byte[] salt, int memoryKib, int iterations, int parallelism,
                           int length, byte[] secret, byte[] associatedData) {
        Argon2Parameters.Builder builder = new Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
                .withVersion(Argon2Parameters.ARGON2_VERSION_13)
                .withSalt(salt)
                .withMemoryAsKB(memoryKib)
                .withIterations(iterations)
                .withParallelism(parallelism);
        if (secret != null) {
            builder.withSecret(secret);
        }
        if (associatedData != null) {
            builder.withAdditional(associatedData);
        }
        Argon2BytesGenerator generator = new Argon2BytesGenerator();
        generator.init(builder.build());
        byte[] out = new byte[length];
        generator.generateBytes(password, out);
        return out;
    }
}
