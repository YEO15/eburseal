/**
 * Task 12: validation of uploaded files, BEFORE anything reaches the dissimulation engine.
 *
 * <p>Only three formats, each for a stated purpose ({@link UploadPurpose}): PDF and PNG to
 * issue, JPEG, PNG and PDF to verify. Everything else (SVG, GIF, BMP, TIFF, WebP, HEIC...) is
 * refused: less code parsing hostile input. A rejected file always gets the same generic 400,
 * which the intrusion detector counts as INPUT_REJECTED; the precise reason goes to the
 * server log only ({@link RejectionReason}, never the file's content).
 */
package tn.supcom.eburseal.upload;
