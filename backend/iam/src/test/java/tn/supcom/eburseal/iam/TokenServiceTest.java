package tn.supcom.eburseal.iam;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class TokenServiceTest {

    private static final Instant T0 = Instant.parse("2026-11-28T12:00:00Z");
    private static final Duration TTL = Duration.ofMinutes(15);
    private static final byte[] IMPLICIT = "eburseal-api-access-v1".getBytes(StandardCharsets.US_ASCII);

    private KeyPair keys;
    private TokenService service;

    @BeforeEach
    void setUp() throws Exception {
        keys = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        service = at(T0);
    }

    private TokenService at(Instant now) {
        return new TokenService(keys.getPrivate(), "k1", Map.of("k1", keys.getPublic()), TTL,
                Clock.fixed(now, ZoneOffset.UTC));
    }

    private String signRaw(String payload, String footer) throws Exception {
        return PasetoV4Public.sign(payload.getBytes(StandardCharsets.UTF_8),
                footer.getBytes(StandardCharsets.UTF_8), IMPLICIT, keys.getPrivate());
    }

    @Test
    void issuedTokenVerifies() throws Exception {
        AccessClaims claims = service.verify(service.issue("alice", "ISSUER", "supcom"));
        assertEquals("alice", claims.subject());
        assertEquals("ISSUER", claims.role());
        assertEquals("supcom", claims.institution());
        assertEquals(T0.plus(TTL), claims.expiresAt());
    }

    @Test
    void expiredTokenIsRejected() throws Exception {
        String token = service.issue("alice", "ISSUER", "supcom");
        assertThrows(InvalidTokenException.class, () -> at(T0.plus(TTL)).verify(token));
        assertDoesNotThrow(() -> at(T0.plus(TTL).minusSeconds(1)).verify(token));
    }

    @Test
    void tokenFromTheFutureIsRejected() throws Exception {
        String token = at(T0.plus(Duration.ofMinutes(5))).issue("alice", "ISSUER", "supcom");
        assertThrows(InvalidTokenException.class, () -> service.verify(token));
    }

    @Test
    void tokenSignedByUntrustedKeyIsRejected() throws Exception {
        KeyPair attacker = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        TokenService forger = new TokenService(attacker.getPrivate(), "k1",
                Map.of("k1", attacker.getPublic()), TTL, Clock.fixed(T0, ZoneOffset.UTC));
        String forged = forger.issue("mallory", "ADMINISTRATEUR", "");
        assertThrows(InvalidTokenException.class, () -> service.verify(forged));
    }

    @Test
    void unknownKidIsRejected() throws Exception {
        String token = new TokenService(keys.getPrivate(), "k2", Map.of("k2", keys.getPublic()), TTL,
                Clock.fixed(T0, ZoneOffset.UTC)).issue("alice", "ISSUER", "supcom");
        assertThrows(InvalidTokenException.class, () -> service.verify(token));
    }

    @Test
    void roleCannotBeChangedWithoutBreakingTheSignature() throws Exception {
        // Attacker edits the readable payload: "UTILISATEUR" (user) becomes "AUDITEUR___"... any edit breaks it.
        String token = service.issue("alice", "UTILISATEUR", "");
        String[] parts = token.split("\\.");
        byte[] body = java.util.Base64.getUrlDecoder().decode(parts[2]);
        String text = new String(body, StandardCharsets.ISO_8859_1);
        int at = text.indexOf("UTILISATEUR");
        assertTrue(at > 0);
        byte[] elevated = "ADMINISTRAT".getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(elevated, 0, body, at, elevated.length);
        String tampered = parts[0] + "." + parts[1] + "."
                + java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(body) + "." + parts[3];
        assertThrows(InvalidTokenException.class, () -> service.verify(tampered));
    }

    @Test
    void duplicateJsonKeysAreRejected() throws Exception {
        // Even correctly signed: two "role" values must never be resolved silently.
        String payload = "{\"iss\":\"eburseal\",\"aud\":\"eburseal-api\",\"sub\":\"alice\","
                + "\"role\":\"UTILISATEUR\",\"role\":\"ADMINISTRATEUR\",\"inst\":\"\","
                + "\"iat\":\"2026-11-28T12:00:00Z\",\"nbf\":\"2026-11-28T12:00:00Z\","
                + "\"exp\":\"2026-11-28T12:15:00Z\",\"jti\":\"1\"}";
        String token = signRaw(payload, "{\"kid\":\"k1\"}");
        assertThrows(InvalidTokenException.class, () -> service.verify(token));
    }

    @Test
    void wrongAudienceIsRejected() throws Exception {
        String payload = "{\"iss\":\"eburseal\",\"aud\":\"other-app\",\"sub\":\"alice\",\"role\":\"ISSUER\","
                + "\"inst\":\"supcom\",\"iat\":\"2026-11-28T12:00:00Z\",\"nbf\":\"2026-11-28T12:00:00Z\","
                + "\"exp\":\"2026-11-28T12:15:00Z\",\"jti\":\"1\"}";
        assertThrows(InvalidTokenException.class, () -> service.verify(signRaw(payload, "{\"kid\":\"k1\"}")));
    }

    @Test
    void excessiveLifetimeIsRejected() throws Exception {
        String payload = "{\"iss\":\"eburseal\",\"aud\":\"eburseal-api\",\"sub\":\"alice\",\"role\":\"ISSUER\","
                + "\"inst\":\"supcom\",\"iat\":\"2026-11-28T12:00:00Z\",\"nbf\":\"2026-11-28T12:00:00Z\","
                + "\"exp\":\"2027-11-28T12:00:00Z\",\"jti\":\"1\"}";
        assertThrows(InvalidTokenException.class, () -> service.verify(signRaw(payload, "{\"kid\":\"k1\"}")));
    }

    @Test
    void tokenWithoutFooterIsRejected() throws Exception {
        String token = service.issue("alice", "ISSUER", "supcom");
        String noFooter = token.substring(0, token.lastIndexOf('.'));
        assertThrows(InvalidTokenException.class, () -> service.verify(noFooter));
    }

    @Test
    void garbageIsRejected() {
        for (String bad : new String[] {null, "", "Bearer x", "v4.public.AAAA.AAAA", "eyJhbGciOiJub25lIn0.e30."}) {
            assertThrows(InvalidTokenException.class, () -> service.verify(bad));
        }
    }

    @Test
    void lifetimeIsBounded() {
        assertThrows(IllegalArgumentException.class, () -> new TokenService(keys.getPrivate(), "k1",
                Map.of("k1", keys.getPublic()), Duration.ofDays(1), Clock.systemUTC()));
        assertThrows(IllegalArgumentException.class, () -> new TokenService(keys.getPrivate(), "k1",
                Map.of("k2", keys.getPublic()), TTL, Clock.systemUTC()));
    }

    @Test
    void invalidClaimsCannotBeIssued() {
        assertThrows(IllegalArgumentException.class, () -> service.issue("alice\r\nX-Injected: 1", "ISSUER", "supcom"));
        assertThrows(IllegalArgumentException.class, () -> service.issue("alice", "issuer", "supcom"));
    }
}
