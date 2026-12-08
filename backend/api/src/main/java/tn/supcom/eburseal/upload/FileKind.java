package tn.supcom.eburseal.upload;

import java.util.Optional;

/**
 * The formats EburSeal accepts, recognised by their first bytes ("magic number"), never by
 * the file name, its extension or the Content-Type sent by the client: all three are chosen
 * by the sender.
 */
public enum FileKind {

    PDF("%PDF-".getBytes(java.nio.charset.StandardCharsets.US_ASCII)),
    PNG(new byte[] {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A}),
    JPEG(new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF});

    private final byte[] magic;

    FileKind(byte[] magic) {
        this.magic = magic;
    }

    /** The kind whose magic number starts {@code content}, or empty (unknown format). */
    public static Optional<FileKind> sniff(byte[] content) {
        if (content == null) {
            return Optional.empty();
        }
        for (FileKind kind : values()) {
            if (startsWith(content, kind.magic)) {
                return Optional.of(kind);
            }
        }
        return Optional.empty();
    }

    private static boolean startsWith(byte[] content, byte[] prefix) {
        if (content.length < prefix.length) {
            return false;
        }
        for (int i = 0; i < prefix.length; i++) {
            if (content[i] != prefix[i]) {
                return false;
            }
        }
        return true;
    }
}
