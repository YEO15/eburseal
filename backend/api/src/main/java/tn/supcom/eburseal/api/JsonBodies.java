package tn.supcom.eburseal.api;

import jakarta.json.Json;
import jakarta.json.JsonConfig;
import jakarta.json.JsonException;
import jakarta.json.JsonObject;
import jakarta.json.JsonReader;
import jakarta.json.JsonReaderFactory;
import jakarta.json.JsonValue.ValueType;
import jakarta.json.stream.JsonParser;
import jakarta.json.stream.JsonParser.Event;
import tn.supcom.eburseal.commun.IssueRequest;
import tn.supcom.eburseal.commun.IssuedDiploma;

import java.io.StringReader;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Strict reading of request bodies (C2).
 * Malformed input is an empty Optional, answered with a generic 400. Refused: oversized body,
 * invalid JSON, trailing data, duplicate keys, missing or unknown fields, wrong types.
 * Types are checked BEFORE use (no exception as control flow); only the two documented
 * refusals of the constructors are caught. Anything else is a bug: it propagates to
 * GlobalExceptionMapper (generic 500 + correlation id) instead of passing for a bad request.
 */
final class JsonBodies {

    static final int MAX_BODY_CHARS = 4096;

    /** Expected fields and their JSON types: exactly these, nothing more, nothing less. */
    private static final Map<String, ValueType> REQUEST_SCHEMA = Map.of(
            "holderRef", ValueType.STRING, "title", ValueType.STRING, "year", ValueType.NUMBER);
    private static final Map<String, ValueType> DIPLOMA_SCHEMA = Map.of(
            "diplomaId", ValueType.STRING, "institution", ValueType.STRING,
            "holderRef", ValueType.STRING, "title", ValueType.STRING, "year", ValueType.NUMBER,
            "kid", ValueType.STRING, "signature", ValueType.STRING);

    /** Contract v5.2, section 1: what an issuer sends to issue one diploma ("mention" is optional). */
    record Issuance(String name, String title, Optional<String> mention, int year, LocalDate issuedOn,
                    String holderId) {
    }

    private static final Map<String, ValueType> ISSUANCE_SCHEMA = Map.of(
            "name", ValueType.STRING, "title", ValueType.STRING, "year", ValueType.NUMBER,
            "issuedOn", ValueType.STRING, "holderId", ValueType.STRING);
    private static final Map<String, ValueType> ISSUANCE_WITH_MENTION_SCHEMA =
            withField(ISSUANCE_SCHEMA, "mention", ValueType.STRING);

    /** JSON-P reader that rejects duplicate keys, as in AuthResource and TokenService. */
    private static final JsonReaderFactory STRICT_JSON =
            Json.createReaderFactory(Map.of(JsonConfig.KEY_STRATEGY, JsonConfig.KeyStrategy.NONE));

    private JsonBodies() {
    }

    static Optional<IssueRequest> issueRequest(String body) {
        return object(body, REQUEST_SCHEMA).flatMap(json -> build(() -> new IssueRequest(
                text(json, "holderRef"), text(json, "title"), integer(json, "year"))));
    }

    /** Task 15: a strict JSON object with exactly these string fields, as a map, or empty. */
    static Optional<Map<String, String>> strings(String body, String... fields) {
        Map<String, ValueType> schema = new java.util.HashMap<>();
        for (String field : fields) {
            schema.put(field, ValueType.STRING);
        }
        return object(body, schema).map(json -> {
            Map<String, String> values = new java.util.HashMap<>();
            for (String field : fields) {
                values.put(field, json.getString(field));
            }
            return Map.copyOf(values);
        });
    }

    /**
     * Task 9: the issuance body, with exactly these fields (and "mention" or not), each of its
     * type, the date as AAAA-MM-JJ. The values themselves are checked afterwards by DiplomaText
     * and IssueRequest (letters, lengths, year range), which the resource answers with 400.
     */
    static Optional<Issuance> issuance(String body) {
        return object(body, ISSUANCE_SCHEMA)
                .or(() -> object(body, ISSUANCE_WITH_MENTION_SCHEMA))
                .flatMap(json -> date(text(json, "issuedOn")).flatMap(issuedOn -> build(() -> new Issuance(
                        text(json, "name"), text(json, "title"),
                        json.containsKey("mention") ? Optional.of(text(json, "mention")) : Optional.empty(),
                        integer(json, "year"), issuedOn, text(json, "holderId")))));
    }

    static Optional<IssuedDiploma> diploma(String body) {
        return object(body, DIPLOMA_SCHEMA).flatMap(json -> build(() -> new IssuedDiploma(
                text(json, "diplomaId"), text(json, "institution"), text(json, "holderRef"),
                text(json, "title"), integer(json, "year"), text(json, "kid"), text(json, "signature"))));
    }

    /** A JSON object with exactly the schema's fields, each of the schema's type, or empty. */
    private static Optional<JsonObject> object(String body, Map<String, ValueType> schema) {
        if (body == null || body.length() > MAX_BODY_CHARS || !singleValue(body)) {
            return Optional.empty();
        }
        JsonObject json;
        try (JsonReader reader = STRICT_JSON.createReader(new StringReader(body))) {
            json = reader.readObject();
        } catch (JsonException | IllegalStateException e) {
            return Optional.empty();                // invalid JSON, duplicate key, not an object
        }
        if (!json.keySet().equals(schema.keySet())) {
            return Optional.empty();                // missing or unknown field (mass assignment)
        }
        for (Map.Entry<String, ValueType> field : schema.entrySet()) {
            if (json.get(field.getKey()).getValueType() != field.getValue()) {
                return Optional.empty();            // wrong type, including null
            }
        }
        return Optional.of(json);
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

    /**
     * Runs the record constructor, which validates every field. Only its documented refusals
     * become empty: IllegalArgumentException (format, range) and ArithmeticException
     * (intValueExact: not an integer, or too large for an int).
     */
    private static <T> Optional<T> build(Supplier<T> constructor) {
        try {
            return Optional.of(constructor.get());
        } catch (IllegalArgumentException | ArithmeticException e) {
            return Optional.empty();
        }
    }

    /** An ISO date of exactly 10 characters (no sign, no extended year), or empty. */
    private static Optional<LocalDate> date(String value) {
        if (value.length() != 10) {
            return Optional.empty();
        }
        try {
            return Optional.of(LocalDate.parse(value));       // strict: 2026-02-30 is refused
        } catch (DateTimeParseException e) {
            return Optional.empty();
        }
    }

    private static Map<String, ValueType> withField(Map<String, ValueType> schema, String field, ValueType type) {
        Map<String, ValueType> copy = new java.util.HashMap<>(schema);
        copy.put(field, type);
        return Map.copyOf(copy);
    }

    /** Safe: object() already checked that this field is a JSON string. */
    private static String text(JsonObject json, String name) {
        return json.getString(name);
    }

    /** Safe cast: object() already checked that this field is a JSON number. */
    private static int integer(JsonObject json, String name) {
        return json.getJsonNumber(name).intValueExact();   // 2026.5 or 1e99: ArithmeticException
    }
}