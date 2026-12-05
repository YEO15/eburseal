package tn.supcom.eburseal.upload;

import java.util.Set;

/** Why a file is uploaded, and therefore which formats are allowed. */
public enum UploadPurpose {

    /** An institution seals a diploma: the source document, lossless (task 9). */
    ISSUE(Set.of(FileKind.PDF, FileKind.PNG)),

    /** Anyone checks a diploma: a phone photo, a screenshot, a scan or the received PDF (task 10). */
    VERIFY(Set.of(FileKind.JPEG, FileKind.PNG, FileKind.PDF));

    private final Set<FileKind> allowed;

    UploadPurpose(Set<FileKind> allowed) {
        this.allowed = allowed;
    }

    public boolean allows(FileKind kind) {
        return allowed.contains(kind);
    }
}
