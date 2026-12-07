package tn.supcom.eburseal.api;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class JsonBodiesTest {

    private static final String REF = "ab".repeat(32);
    private static final String VALID_DIPLOMA = "{\"diplomaId\":\"3f2b8c1e-9a4d-4c7b-8e2f-1a2b3c4d5e6f\","
            + "\"institution\":\"supcom\",\"holderRef\":\"" + REF + "\",\"title\":\"Licence\","
            + "\"year\":2026,\"kid\":\"supcom-dev-01\",\"signature\":\"" + "A".repeat(86) + "\"}";
    private static final String VALID_REQUEST =
            "{\"holderRef\":\"" + REF + "\",\"title\":\"Licence\",\"year\":2026}";

    @Test
    void validDiplomaIsRead() {
        assertEquals("Licence", JsonBodies.diploma(VALID_DIPLOMA).orElseThrow().title());
    }

    @Test
    void validIssueRequestIsRead() {
        assertEquals(2026, JsonBodies.issueRequest(VALID_REQUEST).orElseThrow().year());
    }

    /** Every malformed diploma gives empty (then a generic 400), never an exception. */
    @Test
    void malformedDiplomasAreRefusedWithoutException() {
        for (String body : new String[] {
                null, "", "{", "[]", "null", "\"text\"",
                VALID_DIPLOMA + "x",                                                         // trailing garbage
                VALID_DIPLOMA.replace("\"title\":\"Licence\"",
                        "\"title\":\"Licence\",\"title\":\"Master\""),                       // duplicate key
                VALID_DIPLOMA.replace("}", ",\"admin\":true}"),                              // unknown field
                VALID_DIPLOMA.replace(",\"kid\":\"supcom-dev-01\"", ""),                     // missing field
                VALID_DIPLOMA.replace("\"year\":2026", "\"year\":\"2026\""),                 // wrong type
                VALID_DIPLOMA.replace("\"year\":2026", "\"year\":2026.5"),                   // not an integer
                VALID_DIPLOMA.replace("\"year\":2026", "\"year\":99999999999"),              // too large
                VALID_DIPLOMA.replace("Licence", "<script>alert(1)</script>"),               // XSS
                VALID_DIPLOMA.replace("Licence", "Licence\\r\\nFAKE LOG ENTRY"),             // CRLF
                " ".repeat(5000) + VALID_DIPLOMA}) {                                         // oversized
            assertTrue(JsonBodies.diploma(body).isEmpty(), String.valueOf(body));
        }
    }

    /** Mass assignment: the client cannot choose the institution (it comes from the token). */
    @Test
    void institutionCannotBeInjectedInIssueRequest() {
        String body = VALID_REQUEST.replace("}", ",\"institution\":\"esatic\"}");
        assertTrue(JsonBodies.issueRequest(body).isEmpty());
    }

    @Test
    void malformedIssueRequestsAreRefusedWithoutException() {
        for (String body : new String[] {
                null, "", "{}", "[1,2]",
                VALID_REQUEST.replace("\"title\":\"Licence\"",
                        "\"title\":\"Licence\",\"title\":\"Master\""),                       // duplicate key
                VALID_REQUEST.replace(REF, "Kouassi Jean"),                                  // name in clear text
                VALID_REQUEST.replace("2026", "true")}) {                                    // wrong type
            assertTrue(JsonBodies.issueRequest(body).isEmpty(), String.valueOf(body));
        }
    }


    /** Wrong types and null are refused by the schema check, before any cast. */
    @Test
    void wrongTypesAndNullsAreRefusedBeforeAnyCast() {
        for (String body : new String[] {
                VALID_DIPLOMA.replace("\"title\":\"Licence\"", "\"title\":42"),              // number for a string
                VALID_DIPLOMA.replace("\"title\":\"Licence\"", "\"title\":null"),            // null
                VALID_DIPLOMA.replace("\"title\":\"Licence\"", "\"title\":[\"Licence\"]"),   // array
                VALID_DIPLOMA.replace("\"year\":2026", "\"year\":null")}) {                  // null number
            assertTrue(JsonBodies.diploma(body).isEmpty(), body);
        }
    }

    /** Exponent bomb: a few characters for a huge number; refused at once, no exception. */
    @Test
    void exponentBombIsRefusedQuickly() {
        String body = VALID_DIPLOMA.replace("\"year\":2026", "\"year\":1e999999999");
        assertTimeoutPreemptively(java.time.Duration.ofSeconds(1),
                () -> assertTrue(JsonBodies.diploma(body).isEmpty()));
    }

    private static final String VALID_ISSUANCE = "{\"name\":\"Awa Koné\",\"title\":\"Licence en Informatique\","
            + "\"year\":2026,\"issuedOn\":\"2026-07-15\",\"holderId\":\"ETU-2026-0001\"}";

    /** Task 9 (contract v5.2): the issuance body, with or without the optional mention. */
    @Test
    void issuanceIsReadWithOrWithoutMention() {
        JsonBodies.Issuance plain = JsonBodies.issuance(VALID_ISSUANCE).orElseThrow();
        assertEquals("Awa Koné", plain.name());
        assertEquals(java.time.LocalDate.of(2026, 7, 15), plain.issuedOn());
        assertEquals("ETU-2026-0001", plain.holderId());
        assertTrue(plain.mention().isEmpty());
        String withMention = VALID_ISSUANCE.replace("}", ",\"mention\":\"Très bien\"}");
        assertEquals(java.util.Optional.of("Très bien"), JsonBodies.issuance(withMention).orElseThrow().mention());
    }

    /** Every malformed issuance body gives empty (then a generic 400), never an exception. */
    @Test
    void malformedIssuancesAreRefusedWithoutException() {
        for (String body : new String[] {
                null, "", "{", "[]", "null", "\"text\"",
                VALID_ISSUANCE.replace(",\"holderId\":\"ETU-2026-0001\"", ""),        // holderId is required
                VALID_ISSUANCE.replace("}", ",\"holderRef\":\"" + REF + "\"}"),       // unknown field
                VALID_REQUEST,                                                         // the old body
                VALID_ISSUANCE.replace("\"year\":2026", "\"year\":\"2026\""),         // wrong type
                VALID_ISSUANCE.replace("\"year\":2026", "\"year\":2026.5"),           // not an integer
                VALID_ISSUANCE.replace("\"year\":2026", "\"year\":1e99"),             // too large
                VALID_ISSUANCE.replace("2026-07-15", "2026-7-15"),
                VALID_ISSUANCE.replace("2026-07-15", "15/07/2026"),
                VALID_ISSUANCE.replace("2026-07-15", "2026-02-30"),                   // no such day
                VALID_ISSUANCE.replace("2026-07-15", "+2026-07-15"),
                VALID_ISSUANCE.replace("}", ",\"mention\":null}"),                     // null is not a string
                VALID_ISSUANCE.replace("}", ",\"name\":\"Eve\"}"),                     // duplicate key
                VALID_ISSUANCE + "x",                                                  // trailing data
        }) {
            assertTrue(JsonBodies.issuance(body).isEmpty(), String.valueOf(body));
        }
    }
}