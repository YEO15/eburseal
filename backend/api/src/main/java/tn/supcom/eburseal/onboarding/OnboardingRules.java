package tn.supcom.eburseal.onboarding;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Task 15: the input rules of institution onboarding, without database (unit-tested).
 * Same rules as deploy/db/accounts.sql and onboarding.sql: the database refuses what slips through.
 */
public final class OnboardingRules {

    /** An activation link is valid 72 hours (the database caps it at 7 days). */
    public static final Duration ACTIVATION_TTL = Duration.ofHours(72);

    /** An expired link stays visible (marked expired) this long, then is deleted. */
    public static final Duration EXPIRED_KEPT = Duration.ofDays(30);

    private static final Pattern INSTITUTION_ID = Pattern.compile("[a-z0-9](?:[a-z0-9-]{0,38}[a-z0-9])");
    /** Letters of any language, digits, and the punctuation found in real institution names. */
    private static final Pattern NAME = Pattern.compile("[\\p{L}\\p{M}\\p{N}][\\p{L}\\p{M}\\p{N} .,'’&()/-]{0,118}[\\p{L}\\p{M}\\p{N}.)]");
    private static final Pattern LOGIN = Pattern.compile("[A-Za-z0-9._@-]{3,64}");
    /** 32 random bytes in base64url without padding. */
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z0-9_-]{43}");
    private static final Set<String> DECOY_LOGINS = Set.of("admin", "administrator", "root", "test", "eburseal");
    private static final SecureRandom RANDOM = new SecureRandom();

    private OnboardingRules() {
    }

    public static Optional<String> institutionId(String value) {
        return value != null && INSTITUTION_ID.matcher(value).matches() && !value.contains("--")
                ? Optional.of(value) : Optional.empty();
    }

    /** Trimmed; no double spaces, no control characters, 2 to 120 characters. */
    public static Optional<String> name(String value) {
        if (value == null) {
            return Optional.empty();
        }
        String name = value.strip();
        return NAME.matcher(name).matches() && !name.contains("  ") ? Optional.of(name) : Optional.empty();
    }

    /** A staff login: the account rules, minus the decoy names (they never become real accounts). */
    public static Optional<String> login(String value) {
        return value != null && LOGIN.matcher(value).matches()
                && !DECOY_LOGINS.contains(value.toLowerCase(Locale.ROOT)) ? Optional.of(value) : Optional.empty();
    }

    public static Optional<String> status(String value) {
        return "ACTIVE".equals(value) || "SUSPENDED".equals(value) ? Optional.of(value) : Optional.empty();
    }

    /** Task 16: an account is never deleted, only disabled (the audit log keeps its name). */
    public static Optional<String> accountStatus(String value) {
        return "ACTIVE".equals(value) || "DISABLED".equals(value) ? Optional.of(value) : Optional.empty();
    }

    public static boolean wellFormedToken(String token) {
        return token != null && TOKEN.matcher(token).matches();
    }

    /** A new single-use activation token: 256 random bits. */
    public static String newToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** What the database keeps: SHA-256 of the token, so a stolen table activates nothing. */
    public static byte[] tokenHash(String token) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
