package tn.supcom.eburseal.template;

import java.text.Normalizer;
import java.time.LocalDate;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * What is written on ONE diploma. The holder's name is used to fill in the page and is never
 * stored, logged or signed: the signed record keeps only an HMAC of the student number.
 *
 * <p>Every value is normalized (NFC, single spaces) and checked against a whitelist: letters of
 * any language, digits where they make sense, and the punctuation found in names and titles.
 * Control characters, bidirectional overrides and markup are refused, so nothing printed can
 * hide or reorder text.
 */
public record DiplomaText(String name, String title, Optional<String> mention, LocalDate issuedOn,
                          Optional<String> holderId) {

    private static final Pattern NAME = Pattern.compile("[\\p{L}\\p{M}][\\p{L}\\p{M} '’.-]{0,118}[\\p{L}\\p{M}.]");
    private static final Pattern TITLE = Pattern.compile("[\\p{L}\\p{M}\\p{N}][\\p{L}\\p{M}\\p{N} .,'’()/&-]{0,118}[\\p{L}\\p{M}\\p{N}.)]");
    private static final Pattern MENTION = Pattern.compile("[\\p{L}\\p{M}][\\p{L}\\p{M} '’-]{0,38}[\\p{L}\\p{M}]");
    /** Student number, after normalization: upper case, no spaces; hyphens, dots and slashes kept. */
    private static final Pattern HOLDER = Pattern.compile("[A-Z0-9][A-Z0-9./-]{0,39}");
    /** Any kind of space, including no-break spaces pasted from a spreadsheet. */
    private static final String SPACES = "[\\s\\u00A0\\u2007\\u202F]+";
    static final LocalDate FIRST_DATE = LocalDate.of(1950, 1, 1);

    public DiplomaText {
        Objects.requireNonNull(issuedOn, "issuedOn");
        name = check(clean(name), NAME, "name");
        title = check(clean(title), TITLE, "title");
        mention = Objects.requireNonNull(mention, "mention").map(DiplomaText::clean).filter(m -> !m.isEmpty())
                .map(m -> check(m, MENTION, "mention"));
        holderId = Objects.requireNonNull(holderId, "holderId").map(DiplomaText::normalizeHolder)
                .filter(h -> !h.isEmpty()).map(h -> check(h, HOLDER, "holderId"));
        if (issuedOn.isBefore(FIRST_DATE) || issuedOn.isAfter(LocalDate.now().plusYears(1))) {
            throw new IllegalArgumentException("issuedOn out of range");
        }
    }

    /** Agreed with task 9: trim, upper case, no spaces (hyphens kept: AB-12 and A-B12 differ). */
    public static String normalizeHolder(String raw) {
        return raw == null ? "" : Normalizer.normalize(raw, Normalizer.Form.NFKC).replaceAll(SPACES, "")
                .toUpperCase(Locale.ROOT);
    }

    static String clean(String raw) {
        return raw == null ? "" : Normalizer.normalize(raw, Normalizer.Form.NFC).replaceAll(SPACES, " ").strip();
    }

    private static String check(String value, Pattern rule, String what) {
        if (!rule.matcher(value).matches()) {
            throw new IllegalArgumentException(what + " has invalid characters or length");
        }
        return value;
    }
}
