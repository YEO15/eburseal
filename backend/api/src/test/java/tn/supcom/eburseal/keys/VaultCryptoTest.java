package tn.supcom.eburseal.keys;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.security.Signature;
import java.util.Arrays;
import java.util.Base64;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tn.supcom.eburseal.commun.keys.InstitutionKeys;
import tn.supcom.eburseal.commun.keys.InstitutionPurpose;
import tn.supcom.eburseal.commun.keys.KeyStatus;
import tn.supcom.eburseal.commun.keys.PlatformPurpose;
import tn.supcom.eburseal.commun.keys.VerificationKeys;

/** Task 13: sealing, signing and purpose-bound derivation, without database. */
class VaultCryptoTest {

    private static byte[] master(int fill) {
        byte[] m = new byte[32];
        Arrays.fill(m, (byte) fill);
        return m;
    }

    private final VaultCrypto crypto = new VaultCrypto(master(7));
    private final InstitutionKeyRecord supcom = crypto.create("supcom-20261205", "supcom");

    @Test
    void signsWithTheSealedSeedAndVerifiesWithThePublicKey() throws Exception {
        InstitutionKeys keys = crypto.signing(supcom);
        byte[] message = "diploma payload".getBytes(StandardCharsets.UTF_8);
        byte[] signature = keys.sign(message);
        VerificationKeys check = crypto.verification(supcom, KeyStatus.ACTIVE);
        Signature verifier = Signature.getInstance("Ed25519");
        verifier.initVerify(check.publicKey());
        verifier.update(message);
        assertTrue(verifier.verify(signature));
        assertEquals("supcom-20261205", keys.kid());
        assertEquals("supcom", check.institution());
    }

    @Test
    void storesNoSecretInClear() {
        assertEquals(32, supcom.publicKey().length);
        assertEquals(KeySealer.SEALED, supcom.sealedSeed().length);
        assertEquals(KeySealer.SEALED, supcom.sealedMarkKey().length);
        assertFalse(crypto.signing(supcom).toString().matches(".*[A-Za-z0-9+/]{40,}.*"), "no key in toString");
    }

    @Test
    void derivesTheSameKeyForIssuingAndVerifyingAndOneKeyPerPurpose() {
        byte[] issue = crypto.signing(supcom).derive(InstitutionPurpose.WATERMARK, 32);
        byte[] verify = crypto.verification(supcom, KeyStatus.RETIRED).derive(InstitutionPurpose.WATERMARK, 32);
        byte[] fingerprint = crypto.signing(supcom).derive(InstitutionPurpose.FINGERPRINT, 32);
        assertArrayEquals(issue, verify);
        assertFalse(Arrays.equals(issue, fingerprint), "watermark and fingerprint keys differ");
        InstitutionKeyRecord esatic = crypto.create("esatic-20261205", "esatic");
        assertFalse(Arrays.equals(issue, crypto.signing(esatic).derive(InstitutionPurpose.WATERMARK, 32)),
                "two institutions never share a mark key");
    }

    @Test
    void platformKeysAreStablePerMasterAndPerPurpose() {
        byte[] placement = crypto.platform().derive(PlatformPurpose.PLACEMENT, 32);
        assertArrayEquals(placement, new VaultCrypto(master(7)).platform().derive(PlatformPurpose.PLACEMENT, 32),
                "same master after a restart: same platform keys");
        assertFalse(Arrays.equals(placement, crypto.platform().derive(PlatformPurpose.SEAL_ENCRYPTION, 32)));
        assertFalse(Arrays.equals(placement, new VaultCrypto(master(8)).platform().derive(PlatformPurpose.PLACEMENT, 32)));
    }

    @Test
    void anotherMasterKeyCannotOpenTheSealedKeys() {
        VaultCrypto other = new VaultCrypto(master(8));
        assertThrows(IllegalStateException.class, () -> other.signing(supcom).sign(new byte[] {1}));
        assertThrows(IllegalStateException.class, () -> other.signing(supcom).derive(InstitutionPurpose.WATERMARK, 32));
    }

    @Test
    void aSealedKeyMovedToAnotherRowOrColumnNoLongerOpens() throws Exception {
        // An attacker with write access to the table copies SUP'COM's sealed seed into a key row
        // of his own institution: the associated data (kid, institution, column) does not match.
        InstitutionKeyRecord forged = crypto.create("evil-20261205", "evil");
        set(forged, "sealedSeed", supcom.sealedSeed());
        assertThrows(IllegalStateException.class, () -> crypto.signing(forged).sign(new byte[] {1}));
        // The mark key put in place of the seed: refused too.
        InstitutionKeyRecord swapped = crypto.create("supcom-20261206", "supcom");
        set(swapped, "sealedSeed", swapped.sealedMarkKey());
        assertThrows(IllegalStateException.class, () -> crypto.signing(swapped).sign(new byte[] {1}));
        // One flipped bit: refused.
        byte[] altered = supcom.sealedSeed();
        altered[20] ^= 1;
        set(supcom, "sealedSeed", altered);
        assertThrows(IllegalStateException.class, () -> crypto.signing(supcom).sign(new byte[] {1}));
    }

    @Test
    void derivedKeysHave16To64Bytes() {
        assertThrows(IllegalArgumentException.class, () -> crypto.platform().derive(PlatformPurpose.SYNC_PATTERN, 8));
        assertThrows(IllegalArgumentException.class, () -> crypto.signing(supcom).derive(InstitutionPurpose.FINGERPRINT, 65));
        assertEquals(64, crypto.platform().derive(PlatformPurpose.SYNC_PATTERN, 64).length);
    }

    @Test
    void masterKeyIsRequiredAndChecked() {
        String good = Base64.getUrlEncoder().withoutPadding().encodeToString(master(1));
        assertEquals(32, KeyVault.master(Map.of(KeyVault.MASTER_PROPERTY, good)::get).length);
        assertThrows(IllegalStateException.class, () -> KeyVault.master(Map.<String, String>of()::get));
        assertThrows(IllegalStateException.class, () -> KeyVault.master(Map.of(KeyVault.MASTER_PROPERTY, "${ENC::x}")::get));
        assertThrows(IllegalStateException.class, () -> KeyVault.master(Map.of(KeyVault.MASTER_PROPERTY, "c2hvcnQ")::get));
    }

    private static void set(Object target, String field, byte[] value) throws Exception {
        Field f = InstitutionKeyRecord.class.getDeclaredField(field);
        f.setAccessible(true);
        f.set(target, value);
    }
}
