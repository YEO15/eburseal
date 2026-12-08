package tn.supcom.eburseal.upload;

/**
 * A file that must not reach the engine. Checked on purpose: every caller has to decide
 * what to answer (a generic 400). No message and no stack trace: only the reason, for the
 * server log; the cause is dropped so that no detail of the hostile file is kept.
 */
public final class RejectedUploadException extends Exception {

    private static final long serialVersionUID = 1L;

    private final RejectionReason reason;

    public RejectedUploadException(RejectionReason reason) {
        super(null, null, false, false);
        this.reason = reason;
    }

    public RejectionReason reason() {
        return reason;
    }
}
