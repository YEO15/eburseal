package tn.supcom.eburseal.api;

import jakarta.json.Json;
import jakarta.json.JsonConfig;
import jakarta.json.JsonException;
import jakarta.json.JsonNumber;
import jakarta.json.JsonObject;
import jakarta.json.JsonReader;
import jakarta.json.JsonReaderFactory;
import jakarta.json.JsonString;
import jakarta.json.stream.JsonParser;
import jakarta.json.stream.JsonParser.Event;
import tn.supcom.eburseal.commun.IssueRequest;
import tn.supcom.eburseal.commun.IssuedDiploma;

import java.io.StringReader;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Strict reading of request bodies (C2).
 * Malformed input never becomes an exception that could leak internal details:
 * it is an empty Optional, answered with a generic 400.
 * Refused: oversized body, invalid JSON, trailing data, duplicate keys,
 * missing or unknown fields, wrong types.
 */
final class JsonBodies {

    static final int MAX_BODY_CHARS = 4096;

    private static final Set<String> REQUEST_FIELDS = Set.of("holderRef", "title", "year");
    private static final Set<String> DIPLOMA_FIELDS =
            Set.of("diplomaId", "institution", "holderRef", "title", "year", "kid", "signature");

    /** JSON-P reader that rejects duplicate keys, as in AuthResource and TokenService. */
    private static final JsonReaderFactory STRICT_JSON =
            Json.createReaderFactory(Map.of(JsonConfig.KEY_STRATEGY, JsonConfig.KeyStrategy.NONE));

    private JsonBodies() {
    }

    static Optional<IssueRequest> issueRequest(String body) {
        return object(body, REQUEST_FIELDS).flatMap(json -> build(() -> new IssueRequest(
                text(json, "holderRef"), text(json, "title"), integer(json, "year"))));
    }

    static Optional<IssuedDiploma> diploma(String body) {
        return object(body, DIPLOMA_FIELDS).flatMap(json -> build(() -> new IssuedDiploma(
                text(json, "diplomaId"), text(json, "institution"), text(json, "holderRef"),
                text(json, "title"), integer(json, "year"), text(json, "kid"), text(json, "signature"))));
    }

    /** A JSON object with exactly the expected fields, or empty. */
    private static Optional<JsonObject> object(String body, Set<String> fields) {
        if (body == null || body.length() > MAX_BODY_CHARS || !singleValue(body)) {
            return Optional.empty();
        }
        try (JsonReader reader = STRICT_JSON.createReader(new StringReader(body))) {
            JsonObject json = reader.readObject();
            return json.keySet().equals(fields) ? Optional.of(json) : Optional.empty();
        } catch (JsonException | IllegalStateException e) {
            return Optional.empty();
        }
    }

    /**
     * True only if the body is exactly one JSON object or array, with nothing after it.
     * readObject() alone stops after the first value and silently ignores trailing data
     * ("{...}x"), so the same message could be read differently by another component.
     */
    private static boolean singleValue(String body) {
        try (JsonParser parser = Json.createParser(new StringReader(body))) {
            int depth = 0;
            while (parser.hasNext()) {
                Event event = parser.next();
                if (event == Event.START_OBJECT || event == Event.START_ARRAY) {
                    depth++;
                } else if (event == Event.END_OBJECT || event == Event.END_ARRAY) {
                    depth--;
                    if (depth == 0) {
                        return !parser.hasNext();   // anything after the closing brace: refused
                    }
                }
            }
            return false;                           // empty body or a bare value ("null", "text")
        } catch (JsonException | IllegalStateException e) {
            return false;
        }
    }

    /** Runs the record constructor (which validates every field); any refusal becomes empty. */
    private static <T> Optional<T> build(Supplier<T> constructor) {
        try {
            return Optional.of(constructor.get());
        } catch (RuntimeException e) {
            return Optional.empty();
        }
    }

    private static String text(JsonObject json, String name) {
        return ((JsonString) json.get(name)).getString();      // not a string: ClassCastException
    }

    private static int integer(JsonObject json, String name) {
        return ((JsonNumber) json.get(name)).intValueExact();  // not an integer: exception
    }
}