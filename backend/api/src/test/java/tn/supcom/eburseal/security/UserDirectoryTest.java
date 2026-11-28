package tn.supcom.eburseal.security;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class UserDirectoryTest {

    private static final String HASH = "$argon2id$v=19$m=19456,t=2,p=1$c2FsdHNhbHRzYWx0c2FsdA$aGFzaGhhc2hoYXNoaGFzaGhhc2hoYXNoaGFzaGhhc2g";

    @Test
    void validLinesAreLoaded() {
        Map<String, UserDirectory.Account> accounts = UserDirectory.parse(List.of(
                "# comment", "", "alice:ISSUER:supcom:" + HASH, "bob:UTILISATEUR::" + HASH));
        assertEquals(2, accounts.size());
        assertEquals("supcom", accounts.get("alice").institution());
        assertEquals("", accounts.get("bob").institution());
    }

    @Test
    void invalidLinesAreIgnoredNeverGuessed() {
        Map<String, UserDirectory.Account> accounts = UserDirectory.parse(List.of(
                "eve:ROOT:supcom:" + HASH,                 // unknown role
                "mallory:ISSUER:supcom:plaintext",         // not an Argon2id hash
                "a b:ISSUER:supcom:" + HASH,               // invalid login
                "alice:ISSUER:supcom:" + HASH,
                "alice:ADMINISTRATEUR::" + HASH));         // duplicate: first one wins
        assertEquals(1, accounts.size());
        assertEquals("ISSUER", accounts.get("alice").role());
    }
}
