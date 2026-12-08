package tn.supcom.eburseal.api;

import jakarta.annotation.security.RolesAllowed;
import org.junit.jupiter.api.Test;
import tn.supcom.eburseal.commun.IssuedDiploma;
import tn.supcom.eburseal.persistence.DiplomaQuery;
import tn.supcom.eburseal.persistence.DiplomaRecord;
import tn.supcom.eburseal.persistence.DiplomaRepository;
import tn.supcom.eburseal.security.Roles;

import java.lang.reflect.Method;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Task 26: the list of an institution's diplomas (contract v5.2, section 3). */
class DiplomaListTest {

    private static final IssuedDiploma DIPLOMA = new IssuedDiploma(
            "3f2b8c1e-9a4d-4c7b-8e2f-1a2b3c4d5e6f", "supcom", "ab".repeat(32),
            "Licence", 2026, "supcom-20261128", "A".repeat(86));

    /** INSTITUTION_ADMIN may read the list; copies, read and revocation stay ISSUER only. */
    @Test
    void theListIsOpenToIssuersAndInstitutionAdmins() throws Exception {
        Method list = DiplomaResource.class.getMethod("list", String.class, String.class, String.class, String.class);
        assertArrayEquals(new String[] {Roles.ISSUER, Roles.INSTITUTION_ADMIN}, list.getAnnotation(RolesAllowed.class).value());
        Method revoke = DiplomaResource.class.getMethod("revoke", String.class);
        assertNull(revoke.getAnnotation(RolesAllowed.class));          // the class rule: ISSUER only
    }

    @Test
    void anItemHasTheContractFieldsAndNeverTheHolder() {
        DiplomaRecord valid = DiplomaRecord.of(DIPLOMA, Instant.parse("2026-07-15T10:00:00Z"));
        DiplomaRepository.Page page = new DiplomaRepository.Page(List.of(new DiplomaRepository.Row(valid, 3)), 1, 137, 6);
        Map<String, Object> answer = DiplomaResource.listAnswer(DiplomaQuery.parse(null, null, null, null).orElseThrow(), page);

        assertEquals(Set.of("items", "page", "size", "total", "counts"), answer.keySet());
        Map<?, ?> item = (Map<?, ?>) ((List<?>) answer.get("items")).get(0);
        assertEquals(Set.of("diplomaId", "title", "year", "issuedAt", "revokedAt", "copies"), item.keySet());
        assertEquals("2026-07-15T10:00:00Z", item.get("issuedAt"));
        assertNull(item.get("revokedAt"));
        assertEquals(3L, item.get("copies"));
        assertEquals(Map.of("issued", 137L, "valid", 131L, "revoked", 6L), answer.get("counts"));
    }

    @Test
    void aRevokedItemGivesItsDate() {
        DiplomaRecord revoked = DiplomaRecord.of(DIPLOMA, Instant.parse("2026-07-15T10:00:00Z"));
        revoked.revoke(Instant.parse("2026-12-01T09:30:00Z"));
        DiplomaRepository.Page page = new DiplomaRepository.Page(List.of(new DiplomaRepository.Row(revoked, 1)), 1, 1, 1);
        Map<String, Object> answer = DiplomaResource.listAnswer(DiplomaQuery.parse(null, null, "revoked", null).orElseThrow(), page);
        Map<?, ?> item = (Map<?, ?>) ((List<?>) answer.get("items")).get(0);
        assertEquals("2026-12-01T09:30:00Z", item.get("revokedAt"));
    }
}
