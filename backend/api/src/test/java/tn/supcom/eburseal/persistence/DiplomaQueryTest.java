package tn.supcom.eburseal.persistence;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Task 26: the filters of the list are read strictly (contract v5.2, section 3). */
class DiplomaQueryTest {

    private static DiplomaQuery ok(String page, String size, String state, String q) {
        return DiplomaQuery.parse(page, size, state, q).orElseThrow();
    }

    @Test
    void defaultsArePageZeroOfTwenty() {
        DiplomaQuery query = ok(null, null, null, null);
        assertEquals(0, query.page());
        assertEquals(20, query.size());
        assertNull(query.state());
        assertNull(query.q());
        assertEquals(40, ok("2", "20", null, null).offset());
    }

    @Test
    void refusesWhatTheContractDoesNotAllow() {
        for (String[] bad : new String[][] {
                {"-1", null, null, null}, {"x", null, null, null}, {"10001", null, null, null},
                {null, "0", null, null}, {null, "101", null, null}, {null, "1e2", null, null},
                {null, null, "VALID", null}, {null, null, "all", null}, {null, null, "", null},
                {null, null, null, ""}, {null, null, null, "   "}, {null, null, null, "x".repeat(65)},
                {null, null, null, "a\u0000b"}}) {
            assertEquals(Optional.empty(), DiplomaQuery.parse(bad[0], bad[1], bad[2], bad[3]), String.join("|", String.valueOf(bad[0]),
                    String.valueOf(bad[1]), String.valueOf(bad[2]), String.valueOf(bad[3])));
        }
    }

    @Test
    void acceptsBothStatesAndAStrippedSearch() {
        assertEquals("valid", ok(null, null, "valid", null).state());
        assertEquals("revoked", ok(null, null, "revoked", null).state());
        assertEquals("Licence", ok(null, "100", null, "  Licence ").q());
    }

    /** LIKE wildcards typed by the user are data: "100%" must not match everything. */
    @Test
    void theTitleSearchEscapesWildcards() {
        assertEquals("%licence%", ok(null, null, null, "LICENCE").titlePattern());
        assertEquals("%100\\%\\_a\\\\b%", ok(null, null, null, "100%_a\\b").titlePattern());
    }

    /** The reference is the beginning of a diploma id: 8 to 36 of [0-9a-f-], any case. */
    @Test
    void aReferenceIsSearchedOnlyWhenItLooksLikeOne() {
        assertEquals(Optional.of("3f2b8c1e%"), ok(null, null, null, "3F2B8C1E").referencePrefix());
        assertEquals(Optional.of("3f2b8c1e-9a4d%"), ok(null, null, null, "3f2b8c1e-9a4d").referencePrefix());
        assertTrue(ok(null, null, null, "3f2b8c1").referencePrefix().isEmpty());       // 7: too short
        assertTrue(ok(null, null, null, "Licence").referencePrefix().isEmpty());
    }
}
