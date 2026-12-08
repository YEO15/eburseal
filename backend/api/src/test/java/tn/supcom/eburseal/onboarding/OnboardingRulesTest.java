package tn.supcom.eburseal.onboarding;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Task 15: what the platform administrator and an activation link may contain. */
class OnboardingRulesTest {

    @Test
    void institutionIdIsShortLowercaseAndClean() {
        assertTrue(OnboardingRules.institutionId("supcom").isPresent());
        assertTrue(OnboardingRules.institutionId("univ-fhb-2").isPresent());
        assertTrue(OnboardingRules.institutionId("a".repeat(40)).isPresent());
        for (String bad : new String[] {null, "", "a", "a".repeat(41), "SupCom", "-supcom", "supcom-",
                "sup--com", "sup com", "sup_com", "supcom\n", "../etc", "supçom"}) {
            assertTrue(OnboardingRules.institutionId(bad).isEmpty(), String.valueOf(bad));
        }
    }

    @Test
    void namesOfRealInstitutionsAreAccepted() {
        assertEquals("SUP'COM", OnboardingRules.name("  SUP'COM ").orElseThrow());
        assertTrue(OnboardingRules.name("Université Félix Houphouët-Boigny").isPresent());
        assertTrue(OnboardingRules.name("École Supérieure Africaine des TIC (ESATIC)").isPresent());
        assertTrue(OnboardingRules.name("Arts & Métiers, Tunis").isPresent());
        assertTrue(OnboardingRules.name("جامعة قرطاج").isPresent());
    }

    @Test
    void namesThatCouldInjectOrMisleadAreRefused() {
        for (String bad : new String[] {null, "", "A", "a".repeat(121), "<script>", "x\ny", "x\u0000y",
                "Sup  Com", "{\"a\"}", "x;drop", "x‮y", "=cmd()", "-x"}) {
            assertTrue(OnboardingRules.name(bad).isEmpty(), String.valueOf(bad));
        }
    }

    @Test
    void loginsFollowTheAccountRulesAndNeverADecoy() {
        assertTrue(OnboardingRules.login("dir.supcom").isPresent());
        assertTrue(OnboardingRules.login("k.kone@univ-fhb.ci").isPresent());
        for (String bad : new String[] {null, "ab", "a".repeat(65), "Admin", "ROOT", "test", "eburseal",
                "a b", "a/b", "é.k"}) {
            assertTrue(OnboardingRules.login(bad).isEmpty(), String.valueOf(bad));
        }
    }

    @Test
    void onlyTwoStatusesCanBeSet() {
        assertTrue(OnboardingRules.status("ACTIVE").isPresent());
        assertTrue(OnboardingRules.status("SUSPENDED").isPresent());
        assertTrue(OnboardingRules.status("PENDING").isEmpty());
        assertTrue(OnboardingRules.status("active").isEmpty());
        assertTrue(OnboardingRules.status(null).isEmpty());
    }

    @Test
    void accountsAreDisabledNeverDeleted() {
        assertTrue(OnboardingRules.accountStatus("ACTIVE").isPresent());
        assertTrue(OnboardingRules.accountStatus("DISABLED").isPresent());
        assertTrue(OnboardingRules.accountStatus("DELETED").isEmpty());
        assertTrue(OnboardingRules.accountStatus("SUSPENDED").isEmpty());
        assertTrue(OnboardingRules.accountStatus(null).isEmpty());
    }

    @Test
    void tokensAreRandomWellFormedAndStoredHashed() {
        String a = OnboardingRules.newToken();
        String b = OnboardingRules.newToken();
        assertTrue(OnboardingRules.wellFormedToken(a));
        assertNotEquals(a, b);
        assertEquals(32, OnboardingRules.tokenHash(a).length);
        assertArrayEquals(OnboardingRules.tokenHash(a), OnboardingRules.tokenHash(a));
        assertFalse(OnboardingRules.wellFormedToken(null));
        assertFalse(OnboardingRules.wellFormedToken(a + "A"));
        assertFalse(OnboardingRules.wellFormedToken(a.substring(1) + "="));
        assertFalse(OnboardingRules.wellFormedToken("a".repeat(42) + "+"));
    }
}
