package tn.supcom.eburseal.moteur;

import org.junit.jupiter.api.Test;
import tn.supcom.eburseal.commun.IssuedDiploma;

import java.util.Arrays;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SealCodecTest {

    static final IssuedDiploma DIPLOMA = new IssuedDiploma(
            "3f2a9c1e-5b7d-4e8a-9c21-7d4e5f6a8b90", "supcom",
            "0778ed6a7a7d8b433b0c9ef96781a824bd7ebbccd01d149f7c24af0453e95dce",
            "Licence en Informatique", 2026, "supcom-20261205",
            "A".repeat(85) + "g");

    @Test
    void roundTripGivesTheSameDiploma() {
        assertEquals(Optional.of(DIPLOMA), SealCodec.decode(SealCodec.encode(DIPLOMA)));
    }

    /** Binary, not JSON: a usual diploma is about 200 bytes, the seal stays small. */
    @Test
    void aUsualDiplomaIsCompact() {
        int size = SealCodec.encode(DIPLOMA).length;
        assertTrue(size < 220, size + " bytes");
    }

    /** Accented titles and non-Latin letters survive (UTF-8, length in bytes). */
    @Test
    void keepsAnyLetterOfTheTitle() {
        IssuedDiploma accented = new IssuedDiploma(DIPLOMA.diplomaId(), DIPLOMA.institution(),
                DIPLOMA.holderRef(), "Diplôme d'Ingénieur en Télécommunications", 2026, DIPLOMA.kid(),
                DIPLOMA.signature());
        assertEquals(Optional.of(accented), SealCodec.decode(SealCodec.encode(accented)));
    }

    /** The largest diploma the rules allow still fits in MAX_BYTES. */
    @Test
    void theLargestDiplomaFits() {
        IssuedDiploma largest = new IssuedDiploma(DIPLOMA.diplomaId(), "a".repeat(40), DIPLOMA.holderRef(),
                "\uD835\uDC00".repeat(120), 2100, "k".repeat(64), DIPLOMA.signature());
        byte[] bytes = SealCodec.encode(largest);
        assertEquals(SealCodec.MAX_BYTES_V1, bytes.length);
        assertEquals(Optional.of(largest), SealCodec.decode(bytes));
        byte[] withName = SealCodec.encode(largest, new byte[NameZoneCheck.BYTES]);
        assertEquals(SealCodec.MAX_BYTES, withName.length);
        assertEquals(Optional.of(largest), SealCodec.decode(withName));
    }

    /** Version 2 carries the name check; version 1 seals are still read, without it. */
    @Test
    void theNameCheckTravelsInVersion2() {
        byte[] check = new byte[NameZoneCheck.BYTES];
        Arrays.fill(check, (byte) 0x5A);
        SealCodec.Content content = SealCodec.decodeContent(SealCodec.encode(DIPLOMA, check)).orElseThrow();
        assertEquals(DIPLOMA, content.diploma());
        assertArrayEquals(check, content.nameCheck().orElseThrow());
        assertEquals(Optional.empty(), SealCodec.decodeContent(SealCodec.encode(DIPLOMA)).orElseThrow().nameCheck());
        byte[] v2 = SealCodec.encode(DIPLOMA, check);
        assertEquals(Optional.empty(), SealCodec.decode(Arrays.copyOf(v2, v2.length - 1)));      // check cut short
        assertThrows(IllegalArgumentException.class, () -> SealCodec.encode(DIPLOMA, new byte[3]));
    }

    /** The name check does not grow the room reserved in the page (watermark and fingerprint keep theirs). */
    @Test
    void theLargestSealStillTakesFourCodewords() {
        assertEquals(4, SealFrame.MAX_CODEWORDS);
        assertEquals(48_960, SealLayer.RESERVED_BLOCKS);
    }

    /** Fail-closed: anything damaged gives empty, never an exception or a half-read diploma. */
    @Test
    void refusesDamagedBytes() {
        byte[] good = SealCodec.encode(DIPLOMA);
        assertEquals(Optional.empty(), SealCodec.decode(Arrays.copyOf(good, good.length - 1)));   // truncated
        assertEquals(Optional.empty(), SealCodec.decode(Arrays.copyOf(good, good.length + 1)));   // extra byte
        byte[] version = good.clone();
        version[0] = 2;
        assertEquals(Optional.empty(), SealCodec.decode(version));                              // unknown version
        byte[] year = good.clone();
        int yearAt = 1 + 16 + 1 + 6 + 32 + 2 + "Licence en Informatique".length();
        year[yearAt] = 0;
        year[yearAt + 1] = 5;                                                                    // year 5
        assertEquals(Optional.empty(), SealCodec.decode(year));
        assertEquals(Optional.empty(), SealCodec.decode(new byte[0]));
        assertEquals(Optional.empty(), SealCodec.decode(null));
        assertEquals(Optional.empty(), SealCodec.decode(new byte[SealCodec.MAX_BYTES + 1]));
    }
}