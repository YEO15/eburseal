package tn.supcom.eburseal.template;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Task 21: where the fields go, read strictly. */
class TemplateLayoutTest {

    private static final String GOOD = "{\"name\":{\"x\":0.5,\"y\":0.42,\"shown\":true},"
            + "\"title\":{\"x\":0.5,\"y\":0.3,\"shown\":true},\"mention\":{\"x\":0.5,\"y\":0.5,\"shown\":false},"
            + "\"date\":{\"x\":0.3,\"y\":0.58,\"shown\":true},\"holder\":{\"x\":0.7,\"y\":0.58,\"shown\":true}}";

    @Test
    void readsAndWritesBack() {
        TemplateLayout layout = TemplateLayout.parse(GOOD).orElseThrow();
        assertFalse(layout.get(TemplateLayout.Field.MENTION).shown());
        assertEquals(0.3, layout.get(TemplateLayout.Field.DATE).x());
        assertEquals(layout, TemplateLayout.parse(layout.toJson().toString()).orElseThrow());
    }

    @Test
    void standardLayoutIsValid() {
        assertTrue(TemplateLayout.parse(TemplateLayout.standard().toJson().toString()).isPresent());
    }

    @Test
    void anythingElseIsRefused() {
        String[] bad = {
            null, "", "[]", "{}", GOOD.replace("\"shown\":true}}", "\"shown\":true},\"extra\":{}}"),
            GOOD.replace("\"name\":{\"x\":0.5,\"y\":0.42,\"shown\":true}", "\"name\":{\"x\":0.5,\"y\":0.42,\"shown\":false}"),
            GOOD.replace("\"x\":0.5,\"y\":0.42", "\"x\":0.99,\"y\":0.42"),
            GOOD.replace("\"x\":0.5,\"y\":0.42", "\"x\":\"0.5\",\"y\":0.42"),
            GOOD.replace("\"shown\":false", "\"shown\":0"),
            GOOD.replace("\"shown\":false}", "\"shown\":false,\"font\":\"Comic\"}"),
            GOOD.replace("{\"name\"", "{\"name\":{\"x\":0.5,\"y\":0.4,\"shown\":true},\"name\""),
            GOOD + "x", "x".repeat(3000)
        };
        for (String json : bad) {
            assertTrue(TemplateLayout.parse(json).isEmpty(), String.valueOf(json));
        }
    }
}
