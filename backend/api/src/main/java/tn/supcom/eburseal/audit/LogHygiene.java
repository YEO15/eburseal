package tn.supcom.eburseal.audit;

import java.util.regex.Pattern;

/**
 * C1: log hygiene. Nothing coming from a request is written to a log as is.
 * <ul>
 *   <li>{@link #field}: audit fields (actor, target) must match a whitelist; anything else
 *       becomes {@value #INVALID}. The raw value is never kept, so a password typed in the
 *       login field or an injection payload cannot end up in the log.</li>
 *   <li>{@link #neutralize}: free text for the server log (e.g. an exception type): CR, LF,
 *       every control character and the Unicode line separators are replaced, so one entry
 *       can never forge a second, fake line (log injection, CWE-117); length is bounded.</li>
 * </ul>
 */
public final class LogHygiene {

    public static final String INVALID = "invalid";
    static final int MAX_FIELD = 64;
    static final int MAX_TEXT = 200;

    /** Letters, digits and . _ : / @ - : enough for logins, ids, "GET:/diplomas/{uuid}". */
    private static final Pattern FIELD = Pattern.compile("[A-Za-z0-9._:/@-]{1," + MAX_FIELD + "}");

    private LogHygiene() {
    }

    /** Whitelisted audit field; null stays null (optional field), anything else is "invalid". */
    public static String field(String value) {
        if (value == null) {
            return null;
        }
        return FIELD.matcher(value).matches() ? value : INVALID;
    }

    /** Free text made safe for a one-line log entry. */
    public static String neutralize(String value) {
        if (value == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(Math.min(value.length(), MAX_TEXT));
        for (int i = 0; i < value.length() && out.length() < MAX_TEXT; i++) {
            char c = value.charAt(i);
            boolean breaksLine = Character.isISOControl(c) || c == ' ' || c == ' ';
            out.append(breaksLine ? '_' : c);
        }
        return out.toString();
    }
}
