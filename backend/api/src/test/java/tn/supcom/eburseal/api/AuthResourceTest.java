package tn.supcom.eburseal.api;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AuthResourceTest {

    private static final String HASH = "a".repeat(56);

    @Test
    void wellFormedRequestIsAccepted() {
        assertTrue(AuthResource.parse("{\"login\":\"alice\",\"password\":\"" + HASH + "\"}").isPresent());
    }

    @Test
    void malformedRequestsAreRefusedWithoutException() {
        for (String body : new String[] {null, "", "{", "[]", "{\"login\":\"alice\"}",
                "{\"login\":\"alice\",\"password\":\"clear-text-password\"}",           // not a client hash
                "{\"login\":\"alice' OR '1'='1\",\"password\":\"" + HASH + "\"}",     // injection attempt
                "{\"login\":\"alice\\r\\nX: 1\",\"password\":\"" + HASH + "\"}",      // CRLF
                "{\"login\":\"alice\",\"login\":\"admin\",\"password\":\"" + HASH + "\"}", // duplicate key
                "{\"login\":\"alice\",\"password\":\"" + HASH + "\",\"role\":\"ADMINISTRATEUR\"}", // extra field
                "{\"login\":1,\"password\":\"" + HASH + "\"}",
                "{\"login\":\"" + "x".repeat(2000) + "\",\"password\":\"" + HASH + "\"}"}) {
            assertTrue(AuthResource.parse(body).isEmpty(), String.valueOf(body));
        }
    }
}
