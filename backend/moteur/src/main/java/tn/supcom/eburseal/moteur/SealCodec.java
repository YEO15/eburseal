package tn.supcom.eburseal.moteur;

import tn.supcom.eburseal.commun.IssuedDiploma;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

/**
 * Task 3: the signed diploma as compact bytes, before encryption and error correction.
 * Every bit hidden in the page costs blocks of the image, so the seal carries binary fields,
 * not JSON: about 200 bytes for a usual diploma, {@value #MAX_BYTES} at most.
 *
 * <p>Format, version 1 (big-endian):
 * <pre>
 *   1 byte   version (1)
 *  16 bytes  diplomaId (UUID)
 *   1 byte   n, then n bytes   institution (ASCII)
 *  32 bytes  holderRef (SHA-256 / HMAC, from its 64 hex characters)
 *   2 bytes  n, then n bytes   title (UTF-8)
 *   2 bytes  year
 *   1 byte   n, then n bytes   kid (ASCII)
 *  64 bytes  signature (Ed25519, from its 86 base64url characters)
 * </pre>
 *  28 bytes  name check ({@link NameZoneCheck}: zone and ink profile of the holder's name; the
 *            name itself is never stored)
 * One format only (no seal was issued before the name check). The largest seal still fits in
 * {@link SealFrame#MAX_CODEWORDS} codewords: the room reserved in the page does not change.
 * Decoding is strict and fail-closed: a wrong version, a length past the end, bytes left over
 * or any field refused by {@link IssuedDiploma} gives {@link Optional#empty()}, never an
 * exception and never a guessed diploma. The signature is NOT checked here (crypto module).
 */
public final class SealCodec {

    public static final int VERSION = 1;
    /** Largest encoding: institution 40, title 120 characters of up to 4 UTF-8 bytes, kid 64, name check. */
    public static final int MAX_BYTES = 1 + 16 + 1 + 40 + 32 + 2 + 120 * 4 + 2 + 1 + 64 + 64 + NameZoneCheck.BYTES;

    /** What a seal holds: the signed diploma and the name check of its page. */
    public record Content(IssuedDiploma diploma, byte[] nameCheck) {
    }

    private static final HexFormat HEX = HexFormat.of();

    private SealCodec() {
    }

    /** {@code nameCheck}: the bytes of {@link NameZoneCheck#measure} for the page of this diploma. */
    public static byte[] encode(IssuedDiploma diploma, byte[] nameCheck) {
        if (nameCheck == null || nameCheck.length != NameZoneCheck.BYTES) {
            throw new IllegalArgumentException("name check missing or of unexpected size");
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream(MAX_BYTES);
        out.write(VERSION);
        UUID id = UUID.fromString(diploma.diplomaId());
        out.writeBytes(ByteBuffer.allocate(16).putLong(id.getMostSignificantBits())
                .putLong(id.getLeastSignificantBits()).array());
        writeShort1(out, diploma.institution().getBytes(StandardCharsets.US_ASCII));
        out.writeBytes(HEX.parseHex(diploma.holderRef()));
        byte[] title = diploma.title().getBytes(StandardCharsets.UTF_8);
        out.write(title.length >> 8);
        out.write(title.length);
        out.writeBytes(title);
        out.write(diploma.year() >> 8);
        out.write(diploma.year());
        writeShort1(out, diploma.kid().getBytes(StandardCharsets.US_ASCII));
        out.writeBytes(Base64.getUrlDecoder().decode(diploma.signature()));
        out.writeBytes(nameCheck);
        return out.toByteArray();
    }

    public static Optional<Content> decode(byte[] bytes) {
        if (bytes == null || bytes.length > MAX_BYTES) {
            return Optional.empty();
        }
        ByteBuffer in = ByteBuffer.wrap(bytes);
        try {
            if (in.get() != VERSION) {
                return Optional.empty();
            }
            String id = new UUID(in.getLong(), in.getLong()).toString();
            String institution = new String(take(in, in.get() & 0xFF), StandardCharsets.US_ASCII);
            String holderRef = HEX.formatHex(take(in, 32));
            String title = new String(take(in, in.getShort() & 0xFFFF), StandardCharsets.UTF_8);
            int year = in.getShort() & 0xFFFF;
            String kid = new String(take(in, in.get() & 0xFF), StandardCharsets.US_ASCII);
            String signature = Base64.getUrlEncoder().withoutPadding().encodeToString(take(in, 64));
            byte[] nameCheck = take(in, NameZoneCheck.BYTES);
            if (in.hasRemaining()) {
                return Optional.empty();                 // bytes left over: not our format
            }
            return Optional.of(new Content(new IssuedDiploma(id, institution, holderRef, title, year, kid, signature),
                    nameCheck));
        } catch (java.nio.BufferUnderflowException | IllegalArgumentException e) {
            return Optional.empty();                     // truncated, or a field refused
        }
    }

    private static void writeShort1(ByteArrayOutputStream out, byte[] value) {
        out.write(value.length);
        out.writeBytes(value);
    }

    private static byte[] take(ByteBuffer in, int length) {
        byte[] value = new byte[length];
        in.get(value);                                   // BufferUnderflowException if too short
        return value;
    }
}