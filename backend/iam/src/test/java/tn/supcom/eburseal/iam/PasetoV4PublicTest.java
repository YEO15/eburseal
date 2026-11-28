package tn.supcom.eburseal.iam;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Official PASETO v4.public test vectors 4-S-1, 4-S-2, 4-S-3
 * (github.com/paseto-standard/test-vectors, file v4.json), plus negative tests.
 */
class PasetoV4PublicTest {

    private static final HexFormat HEX = HexFormat.of();
    private static final String SEED = "b4cbfb43df4ce210727d953e4a713307fa19bb7d9f85041438d9e11b942a3774";
    private static final String PUBLIC = "1eb9dbbbbc047c03fd70604e0071f0987e16b28b757225c11f00415d0e20b1a2";
    private static final String PAYLOAD = "{\"data\":\"this is a signed message\",\"exp\":\"2022-01-01T00:00:00+00:00\"}";
    private static final String FOOTER = "{\"kid\":\"zVhMiPBP9fRf2snEcT7gFTioeA9COcNy9DfgL1W60haN\"}";

    private static final String TOKEN_1 = "v4.public.eyJkYXRhIjoidGhpcyBpcyBhIHNpZ25lZCBtZXNzYWdlIiwiZXhwIjoiMjAyMi0wMS0wMVQwMDowMDowMCswMDowMCJ9"
            + "bg_XBBzds8lTZShVlwwKSgeKpLT3yukTw6JUz3W4h_ExsQV-P0V54zemZDcAxFaSeef1QlXEFtkqxT1ciiQEDA";
    private static final String TOKEN_2 = "v4.public.eyJkYXRhIjoidGhpcyBpcyBhIHNpZ25lZCBtZXNzYWdlIiwiZXhwIjoiMjAyMi0wMS0wMVQwMDowMDowMCswMDowMCJ9"
            + "v3Jt8mx_TdM2ceTGoqwrh4yDFn0XsHvvV_D0DtwQxVrJEBMl0F2caAdgnpKlt4p7xBnx1HcO-SPo8FPp214HDw"
            + ".eyJraWQiOiJ6VmhNaVBCUDlmUmYyc25FY1Q3Z0ZUaW9lQTlDT2NOeTlEZmdMMVc2MGhhTiJ9";
    private static final String TOKEN_3 = "v4.public.eyJkYXRhIjoidGhpcyBpcyBhIHNpZ25lZCBtZXNzYWdlIiwiZXhwIjoiMjAyMi0wMS0wMVQwMDowMDowMCswMDowMCJ9"
            + "NPWciuD3d0o5eXJXG5pJy-DiVEoyPYWs1YSTwWHNJq6DZD3je5gf-0M4JR9ipdUSJbIovzmBECeaWmaqcaP0DQ"
            + ".eyJraWQiOiJ6VmhNaVBCUDlmUmYyc25FY1Q3Z0ZUaW9lQTlDT2NOeTlEZmdMMVc2MGhhTiJ9";
    private static final byte[] IMPLICIT_3 = "{\"test-vector\":\"4-S-3\"}".getBytes(StandardCharsets.UTF_8);

    private static byte[] utf8(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    private static PrivateKey secret() throws Exception {
        return Ed25519Keys.privateFromSeed(HEX.parseHex(SEED));
    }

    private static PublicKey pub() throws Exception {
        return Ed25519Keys.publicFromRaw(HEX.parseHex(PUBLIC));
    }

    @Test
    void publicKeyEncodingRoundTrips() throws Exception {
        assertEquals(PUBLIC, HEX.formatHex(Ed25519Keys.rawPublic(pub())));
    }

    @Test
    void vector4S1() throws Exception {
        assertEquals(TOKEN_1, PasetoV4Public.sign(utf8(PAYLOAD), new byte[0], new byte[0], secret()));
        assertArrayEquals(utf8(PAYLOAD), PasetoV4Public.verify(TOKEN_1, pub(), new byte[0]));
    }

    @Test
    void vector4S2WithFooter() throws Exception {
        assertEquals(TOKEN_2, PasetoV4Public.sign(utf8(PAYLOAD), utf8(FOOTER), new byte[0], secret()));
        assertArrayEquals(utf8(PAYLOAD), PasetoV4Public.verify(TOKEN_2, pub(), new byte[0]));
        assertArrayEquals(utf8(FOOTER), PasetoV4Public.untrustedFooter(TOKEN_2));
    }

    @Test
    void vector4S3WithImplicitAssertion() throws Exception {
        assertEquals(TOKEN_3, PasetoV4Public.sign(utf8(PAYLOAD), utf8(FOOTER), IMPLICIT_3, secret()));
        assertArrayEquals(utf8(PAYLOAD), PasetoV4Public.verify(TOKEN_3, pub(), IMPLICIT_3));
    }

    @Test
    void wrongImplicitAssertionIsRejected() {
        assertThrows(InvalidTokenException.class, () -> PasetoV4Public.verify(TOKEN_3, pub(), new byte[0]));
    }

    @Test
    void tamperedPayloadIsRejected() {
        // "this is a signed message" -> one character changed in the base64 body.
        String tampered = TOKEN_1.replace("eyJkYXRhIjoidGhpcyBpcyBh", "eyJkYXRhIjoidGhpcyBpcyBi");
        assertThrows(InvalidTokenException.class, () -> PasetoV4Public.verify(tampered, pub(), new byte[0]));
    }

    @Test
    void swappedFooterIsRejected() {
        // The footer is covered by the signature: it cannot be replaced (e.g. to change the kid).
        String other = TOKEN_2.substring(0, TOKEN_2.lastIndexOf('.') + 1) + "eyJraWQiOiJvdGhlciJ9";
        assertThrows(InvalidTokenException.class, () -> PasetoV4Public.verify(other, pub(), new byte[0]));
    }

    @Test
    void otherKeyIsRejected() throws Exception {
        PublicKey other = KeyPairGenerator.getInstance("Ed25519").generateKeyPair().getPublic();
        assertThrows(InvalidTokenException.class, () -> PasetoV4Public.verify(TOKEN_1, other, new byte[0]));
    }

    @Test
    void otherVersionsAndPurposesAreRejected() {
        for (String header : new String[] {"v4.local.", "v3.public.", "v2.public.", "V4.PUBLIC."}) {
            String token = header + TOKEN_1.substring(PasetoV4Public.HEADER.length());
            assertThrows(InvalidTokenException.class, () -> PasetoV4Public.verify(token, pub(), new byte[0]));
        }
    }

    @Test
    void malformedTokensAreRejected() {
        for (String bad : new String[] {null, "", "v4.public.", "v4.public.!!!!", TOKEN_1 + "=",
                TOKEN_1 + ".", "v4.public.AAAA", TOKEN_2 + ".extra", "v4.public." + "A".repeat(5000)}) {
            assertThrows(InvalidTokenException.class, () -> PasetoV4Public.verify(bad, pub(), new byte[0]));
        }
    }

    @Test
    void paeMatchesSpecificationExamples() {
        // PASETO specification, "Pre-Authentication Encoding" examples.
        assertEquals("0000000000000000", HEX.formatHex(PasetoV4Public.pae()));
        assertEquals("01000000000000000000000000000000", HEX.formatHex(PasetoV4Public.pae(new byte[0])));
        assertEquals("020000000000000000000000000000000000000000000000",
                HEX.formatHex(PasetoV4Public.pae(new byte[0], new byte[0])));
        assertEquals("0100000000000000070000000000000050617261676f6e",
                HEX.formatHex(PasetoV4Public.pae(utf8("Paragon"))));
    }
}
