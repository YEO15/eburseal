package tn.supcom.eburseal.persistence;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Task 26 (contract v5.2, section 3): the filters of GET /api/diplomas, read strictly.
 * Anything outside the contract is refused (empty: the route answers 400), never corrected.
 *
 * @param page   page number, from 0
 * @param size   items per page, 1 to {@value #MAX_SIZE}
 * @param state  null (all), "valid" (not revoked) or "revoked"
 * @param q      the search typed by the user, stripped, 1 to 64 characters; null: no search
 */
public record DiplomaQuery(int page, int size, String state, String q) {

    public static final int DEFAULT_SIZE = 20;
    public static final int MAX_SIZE = 100;
    /** 10 000 pages of 100: far beyond any institution, and no integer overflow in page * size. */
    static final int MAX_PAGE = 10_000;
    /** A diploma reference: the beginning of its id, as shown on the issuance report and the screen. */
    private static final Pattern REFERENCE = Pattern.compile("[0-9a-f-]{8,36}");

    /** The query of these raw parameters (null when absent), or empty if one is refused. */
    public static Optional<DiplomaQuery> parse(String page, String size, String state, String q) {
        Optional<Integer> p = number(page, 0, 0, MAX_PAGE);
        Optional<Integer> s = number(size, DEFAULT_SIZE, 1, MAX_SIZE);
        if (p.isEmpty() || s.isEmpty()) {
            return Optional.empty();
        }
        if (state != null && !state.equals("valid") && !state.equals("revoked")) {
            return Optional.empty();
        }
        String search = null;
        if (q != null) {
            search = q.strip();
            if (search.isEmpty() || search.length() > 64 || search.chars().anyMatch(Character::isISOControl)) {
                return Optional.empty();
            }
        }
        return Optional.of(new DiplomaQuery(p.get(), s.get(), state, search));
    }

    /** The title search, for LIKE: lower case, with %, _ and \ escaped (they are data, not patterns). */
    public String titlePattern() {
        String escaped = q.toLowerCase(Locale.ROOT).replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        return "%" + escaped + "%";
    }

    /** The reference search, if q looks like the beginning of a diploma id. */
    public Optional<String> referencePrefix() {
        String lower = q.toLowerCase(Locale.ROOT);
        return REFERENCE.matcher(lower).matches() ? Optional.of(lower + "%") : Optional.empty();
    }

    /** Index of the first item of the page. */
    public int offset() {
        return page * size;
    }

    private static Optional<Integer> number(String raw, int absent, int min, int max) {
        if (raw == null) {
            return Optional.of(absent);
        }
        if (!raw.matches("[0-9]{1,6}")) {
            return Optional.empty();
        }
        int value = Integer.parseInt(raw);
        return value < min || value > max ? Optional.empty() : Optional.of(value);
    }
}
