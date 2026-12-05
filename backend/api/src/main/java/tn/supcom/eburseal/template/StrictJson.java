package tn.supcom.eburseal.template;

import jakarta.json.Json;
import jakarta.json.JsonConfig;
import jakarta.json.JsonException;
import jakarta.json.JsonObject;
import jakarta.json.JsonReader;
import jakarta.json.JsonReaderFactory;
import jakarta.json.stream.JsonParser;
import java.io.StringReader;
import java.util.Map;
import java.util.Optional;

/**
 * Strict reading of a JSON object (C2), as JsonBodies does for the other routes: bounded size,
 * duplicate keys refused, and NOTHING after the object ("{...}x" is refused: readObject() alone
 * would silently ignore it, so another component could read the same message differently).
 */
public final class StrictJson {

    private static final JsonReaderFactory READERS =
            Json.createReaderFactory(Map.of(JsonConfig.KEY_STRATEGY, JsonConfig.KeyStrategy.NONE));

    private StrictJson() {
    }

    public static Optional<JsonObject> object(String body, int maxChars) {
        if (body == null || body.length() > maxChars || !singleObject(body)) {
            return Optional.empty();
        }
        try (JsonReader reader = READERS.createReader(new StringReader(body))) {
            return Optional.of(reader.readObject());
        } catch (JsonException | IllegalStateException e) {
            return Optional.empty();
        }
    }

    private static boolean singleObject(String body) {
        try (JsonParser parser = Json.createParser(new StringReader(body))) {
            if (!parser.hasNext() || parser.next() != JsonParser.Event.START_OBJECT) {
                return false;
            }
            int depth = 1;
            while (depth > 0 && parser.hasNext()) {
                JsonParser.Event event = parser.next();
                if (event == JsonParser.Event.START_OBJECT || event == JsonParser.Event.START_ARRAY) {
                    depth++;
                } else if (event == JsonParser.Event.END_OBJECT || event == JsonParser.Event.END_ARRAY) {
                    depth--;
                }
            }
            return depth == 0 && !parser.hasNext();
        } catch (JsonException | IllegalStateException e) {
            return false;
        }
    }
}
