package tn.supcom.eburseal.security;

import jakarta.json.Json;
import jakarta.json.JsonObject;
import org.junit.jupiter.api.Test;

import java.io.StringReader;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class ProblemDetailsTest {

    private static final String ID = "3f2b8c1e-9a4d-4c7b-8e2f-1a2b3c4d5e6f";

    private static JsonObject parse(String body) {
        return Json.createReader(new StringReader(body)).readObject();
    }

    @Test
    void clientErrorHasFixedFieldsOnly() {
        JsonObject p = parse(ProblemDetails.body(404, null));
        assertEquals(Set.of("type", "title", "status"), p.keySet());
        assertEquals("Not Found", p.getString("title"));
        assertEquals(404, p.getInt("status"));
    }

    @Test
    void serverErrorCarriesTheCorrelationId() {
        JsonObject p = parse(ProblemDetails.body(500, ID));
        assertEquals(ID, p.getString("correlationId"));
        assertEquals("Internal Server Error", p.getString("title"));
    }

    /** JSON injection through the correlation id is impossible. */
    @Test
    void invalidCorrelationIdIsRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> ProblemDetails.body(500, "x\",\"admin\":true,\"y\":\""));
    }

    @Test
    void onlyErrorStatusesAreAccepted() {
        assertThrows(IllegalArgumentException.class, () -> ProblemDetails.body(200, null));
        assertThrows(IllegalArgumentException.class, () -> ProblemDetails.body(302, null));
    }

    @Test
    void unusualStatusGetsAGenericTitle() {
        assertEquals("Client Error", parse(ProblemDetails.body(499, null)).getString("title"));
    }
}