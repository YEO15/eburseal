package tn.supcom.eburseal.upload;

/** Why a file was refused. Server log only: the client always gets the same generic 400. */
public enum RejectionReason {
    EMPTY,
    TOO_LARGE,
    UNKNOWN_FORMAT,
    FORMAT_NOT_ALLOWED,
    IMAGE_TOO_SMALL,
    IMAGE_TOO_LARGE,
    CORRUPTED,
    TRAILING_DATA,
    PDF_ENCRYPTED,
    PDF_PAGE_COUNT,
    PDF_PAGE_SIZE,
    PDF_ACTIVE_CONTENT,
    PDF_EMBEDDED_FILES,
    PDF_IMAGE_TOO_LARGE
}
