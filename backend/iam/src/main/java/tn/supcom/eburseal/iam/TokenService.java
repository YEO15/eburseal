package tn.supcom.eburseal.iam;

import jakarta.json.Json;
import jakarta.json.JsonConfig;
import jakarta.json.JsonException;
import jakarta.json.JsonObject;
import jakarta.json.JsonReader;
import jakarta.json.JsonReaderFactory;
import jakarta.json.JsonString;
import jakarta.json.JsonValue;

import java.io.StringReader;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Issues and verifies short-lived access tokens (PASETO v4.public).
 *
 * <p>Payload: iss, aud, sub, role, inst, iat, nbf, exp, jti. Footer: {"kid": ...} so that
 * signing keys can be rotated. The implicit assertion binds every token to this API: a
 * token signed by the same key for another purpose is rejected.
 *
 * <p>Verification is fail-closed: unknown key, bad signature, duplicate JSON keys,
 * wrong issuer or audience, not yet valid or expired: always {@link InvalidTokenException}.
 */
public final class TokenService {

    public static final String ISSUER = "eburseal";
    public static final String AUDIENCE = "eburseal-api";
    public static final Duration MAX_TTL = Duration.ofHours(1);
    /** Tolerated clock difference between servers. */
    private static final Duration SKEW = Duration.ofSeconds(30);
    private static final byte[] IMPLICIT = "eburseal-api-access-v1".getBytes(StandardCharsets.US_ASCII);
    private static final int MAX_FOOTER_BYTES = 256;

    /** JSON-P reader that rejects duplicate keys ({"role":"USER","role":"ADMINISTRATOR"}). */
    private static final JsonReaderFactory STRICT_JSON =
            Json.createReaderFactory(Map.of(JsonConfig.KEY_STRATEGY, JsonConfig.KeyStrategy.NONE));

    private final PrivateKey signingKey;
    private final String signingKid;
    private final Map<String, PublicKey> trustedKeys;
    private final Duration ttl;
    private final Clock clock;

    public TokenService(PrivateKey signingKey, String signingKid, Map<String, PublicKey> trustedKeys,
                        Duration ttl, Clock clock) {
        this.signingKey = Objects.requireNonNull(signingKey, "signingKey");
        this.signingKid = Objects.requireNonNull(signingKid, "signingKid");
        this.trustedKeys = Map.copyOf(trustedKeys);
        this.ttl = Objects.requireNonNull(ttl, "ttl");
        this.clock = Objects.requireNonNull(clock, "clock");
        if (ttl.isNegative() || ttl.isZero() || ttl.compareTo(MAX_TTL) > 0) {
            throw new IllegalArgumentException("ttl must be between 1 second and " + MAX_TTL);
        }
        if (!this.trustedKeys.containsKey(signingKid)) {
            throw new IllegalArgumentException("the signing kid must be trusted for verification");
        }
    }

    /** Issues a token for an authenticated user. */
    public String issue(String subject, String role, String institution) throws GeneralSecurityException {
        Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        AccessClaims claims = new AccessClaims(subject, role, institution, now, now.plus(ttl),
                UUID.randomUUID().toString());
        String payload = Json.createObjectBuilder()
                .add("iss", ISSUER)
                .add("aud", AUDIENCE)
                .add("sub", claims.subject())
                .add("role", claims.role())
                .add("inst", claims.institution())
                .add("iat", claims.issuedAt().toString())
                .add("nbf", claims.issuedAt().toString())
                .add("exp", claims.expiresAt().toString())
                .add("jti", claims.tokenId())
                .build().toString();
        String footer = Json.createObjectBuilder().add("kid", signingKid).build().toString();
        return PasetoV4Public.sign(payload.getBytes(StandardCharsets.UTF_8),
                footer.getBytes(StandardCharsets.UTF_8), IMPLICIT, signingKey);
    }

    /** Verifies a token and returns its claims. */
    public AccessClaims verify(String token) throws InvalidTokenException {
        PublicKey key = trustedKeys.get(kidOf(token));
        if (key == null) {
            throw new InvalidTokenException("unknown kid");
        }
        JsonObject payload = parse(PasetoV4Public.verify(token, key, IMPLICIT));

        if (!ISSUER.equals(text(payload, "iss")) || !AUDIENCE.equals(text(payload, "aud"))) {
            throw new InvalidTokenException("wrong issuer or audience");
        }
        Instant issuedAt = instant(payload, "iat");
        Instant notBefore = instant(payload, "nbf");
        Instant expiresAt = instant(payload, "exp");
        Instant now = clock.instant();
        if (now.plus(SKEW).isBefore(notBefore) || now.plus(SKEW).isBefore(issuedAt)) {
            throw new InvalidTokenException("not yet valid");
        }
        if (!now.isBefore(expiresAt)) {
            throw new InvalidTokenException("expired");
        }
        if (Duration.between(issuedAt, expiresAt).compareTo(MAX_TTL) > 0) {
            throw new InvalidTokenException("lifetime too long");
        }
        try {
            return new AccessClaims(text(payload, "sub"), text(payload, "role"), text(payload, "inst"),
                    issuedAt, expiresAt, text(payload, "jti"));
        } catch (IllegalArgumentException e) {
            throw new InvalidTokenException("invalid claims");
        }
    }

    private static String kidOf(String token) throws InvalidTokenException {
        byte[] footer = PasetoV4Public.untrustedFooter(token);
        if (footer.length == 0 || footer.length > MAX_FOOTER_BYTES) {
            throw new InvalidTokenException("missing or oversized footer");
        }
        return text(parse(footer), "kid");
    }

    private static JsonObject parse(byte[] utf8) throws InvalidTokenException {
        String json;
        try {
            json = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(utf8)).toString();
        } catch (CharacterCodingException e) {
            throw new InvalidTokenException("not UTF-8");
        }
        try (JsonReader reader = STRICT_JSON.createReader(new StringReader(json))) {
            return reader.readObject();
        } catch (JsonException | IllegalStateException e) {
            throw new InvalidTokenException("invalid JSON");
        }
    }

    private static String text(JsonObject object, String name) throws InvalidTokenException {
        JsonValue value = object.get(name);
        if (!(value instanceof JsonString s)) {
            throw new InvalidTokenException("missing claim " + name);
        }
        return s.getString();
    }

    private static Instant instant(JsonObject object, String name) throws InvalidTokenException {
        try {
            return Instant.parse(text(object, name));
        } catch (DateTimeParseException e) {
            throw new InvalidTokenException("bad date in " + name);
        }
    }
}
