package tn.supcom.eburseal.template;

import jakarta.json.Json;
import jakarta.json.JsonNumber;
import jakarta.json.JsonObject;
import jakarta.json.JsonObjectBuilder;
import jakarta.json.JsonValue;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Where each piece of text goes on the template. Positions only: the font, size and colour are
 * chosen by EburSeal (DiplomaComposer), so that every diploma looks professional.
 *
 * <p>JSON: {"name":{"x":0.5,"y":0.42,"shown":true}, "title":{...}, "mention":{...},
 * "date":{...}, "holder":{...}}. x and y are the CENTRE of the text, as a share of the page
 * width and height. Read strictly: exactly these five fields, each with exactly x, y and shown,
 * numbers in range; anything else is refused. The name is always shown.
 */
public record TemplateLayout(Map<Field, Position> fields) {

    /** The pieces of text a diploma can carry. */
    public enum Field { NAME, TITLE, MENTION, DATE, HOLDER }

    /** Centre of the text, as shares of the page; {@code shown} false hides an optional field. */
    public record Position(double x, double y, boolean shown) {
        public Position {
            if (!(x >= MIN_X && x <= MAX_X) || !(y >= MIN_Y && y <= MAX_Y)) {
                throw new IllegalArgumentException("position out of the page");
            }
        }
    }

    static final double MIN_X = 0.10;
    static final double MAX_X = 0.90;
    static final double MIN_Y = 0.04;
    static final double MAX_Y = 0.96;
    private static final int MAX_JSON_CHARS = 2048;

    public TemplateLayout {
        Map<Field, Position> copy = new EnumMap<>(Field.class);
        copy.putAll(fields);
        if (copy.size() != Field.values().length) {
            throw new IllegalArgumentException("every field needs a position");
        }
        if (!copy.get(Field.NAME).shown()) {
            throw new IllegalArgumentException("the name is always shown");
        }
        fields = Map.copyOf(copy);
    }

    /** A classic layout, centred, for a template just uploaded. */
    public static TemplateLayout standard() {
        return new TemplateLayout(Map.of(
                Field.TITLE, new Position(0.5, 0.30, true),
                Field.NAME, new Position(0.5, 0.42, true),
                Field.MENTION, new Position(0.5, 0.50, true),
                Field.DATE, new Position(0.5, 0.58, true),
                Field.HOLDER, new Position(0.5, 0.63, true)));
    }

    public Position get(Field field) {
        return fields.get(field);
    }

    /** Strict reading of a layout sent by a browser or read back from the database. */
    public static Optional<TemplateLayout> parse(String json) {
        return StrictJson.object(json, MAX_JSON_CHARS).flatMap(TemplateLayout::from);
    }

    /** Same, from an object already read (a field of a larger request). */
    public static Optional<TemplateLayout> from(JsonObject object) {
        if (object.size() != Field.values().length) {
            return Optional.empty();
        }
        Map<Field, Position> fields = new EnumMap<>(Field.class);
        for (Field field : Field.values()) {
            JsonValue value = object.get(key(field));
            if (!(value instanceof JsonObject p) || p.size() != 3
                    || !(p.get("x") instanceof JsonNumber x) || !(p.get("y") instanceof JsonNumber y)
                    || !(p.get("shown") instanceof JsonValue shown)
                    || (shown != JsonValue.TRUE && shown != JsonValue.FALSE)) {
                return Optional.empty();
            }
            try {
                fields.put(field, new Position(x.doubleValue(), y.doubleValue(), shown == JsonValue.TRUE));
            } catch (IllegalArgumentException e) {
                return Optional.empty();
            }
        }
        try {
            return Optional.of(new TemplateLayout(fields));
        } catch (IllegalArgumentException e) {
            return Optional.empty();                // the name hidden
        }
    }

    public JsonObject toJson() {
        JsonObjectBuilder out = Json.createObjectBuilder();
        for (Field field : Field.values()) {
            Position p = fields.get(field);
            out.add(key(field), Json.createObjectBuilder()
                    .add("x", round(p.x())).add("y", round(p.y())).add("shown", p.shown()));
        }
        return out.build();
    }

    static String key(Field field) {
        return field.name().toLowerCase(Locale.ROOT);
    }

    private static double round(double v) {
        return Math.round(v * 10_000) / 10_000.0;
    }
}
