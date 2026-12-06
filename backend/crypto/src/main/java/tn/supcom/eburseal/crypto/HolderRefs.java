package tn.supcom.eburseal.crypto;

import tn.supcom.eburseal.commun.keys.PlatformKeys;
import tn.supcom.eburseal.commun.keys.PlatformPurpose;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * Task 9 (contract v5): the holder's reference, signed in the diploma instead of the student
 * number. {@code holderRef = HMAC-SHA256(platform key HOLDER_REF, institution | 0x00 | number)}.
 *
 * <ul>
 *   <li>The number is never stored nor logged; without the platform key, nobody can test
 *       candidate numbers against a stored reference (a plain SHA-256 of a short number could be
 *       reversed by trying them all).</li>
 *   <li>The institution is part of the input: the same number in two institutions gives two
 *       unrelated references (no linking between institutions).</li>
 *   <li>The 0x00 separator cannot appear in either part, so no two (institution, number) pairs
 *       give the same input ("abc" + "1D" and "abc1" + "D" differ).</li>
 *   <li>The number must already be normalized (DiplomaText.normalizeHolder: NFKC, no spaces,
 *       upper case); the same rule is used to search a number in the list (contract, section 3).</li>
 * </ul>
 */
public final class HolderRefs {

    private static final Pattern INSTITUTION = Pattern.compile("[a-z0-9-]{2,40}");
    private static final Pattern NUMBER = Pattern.compile("[A-Z0-9][A-Z0-9./-]{0,63}");
    private static final HexFormat HEX = HexFormat.of();

    private HolderRefs() {
    }

    /** 64 lowercase hex characters, the format {@code IssueRequest} expects. */
    public static String of(PlatformKeys keys, String institution, String normalizedNumber)
            throws GeneralSecurityException {
        Objects.requireNonNull(keys, "keys");
        if (institution == null || !INSTITUTION.matcher(institution).matches()) {
            throw new IllegalArgumentException("invalid institution");
        }
        if (normalizedNumber == null || !NUMBER.matcher(normalizedNumber).matches()) {
            throw new IllegalArgumentException("student number not normalized");
        }
        byte[] key = keys.derive(PlatformPurpose.HOLDER_REF, 32);
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            mac.update(institution.getBytes(StandardCharsets.US_ASCII));
            mac.update((byte) 0);
            return HEX.formatHex(mac.doFinal(normalizedNumber.getBytes(StandardCharsets.US_ASCII)));
        } finally {
            Arrays.fill(key, (byte) 0);
        }
    }
}