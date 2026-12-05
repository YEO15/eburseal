package tn.supcom.eburseal.imaging;

/**
 * Image work that was not done. Unchecked so that a resource can let it reach
 * {@link ImagingRejectedMapper}, which answers without any detail. No message, no stack trace.
 */
public final class ImagingRejectedException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /** Why: server log only. */
    public enum Reason {
        /** Every slot taken for longer than the wait: 503, try again later. */
        BUSY,
        /** The job exceeded its time limit: the input is treated as hostile (400). */
        TIMEOUT,
        /** The job refused its input (IllegalArgumentException, IOException): 400. */
        REFUSED
    }

    private final Reason reason;

    public ImagingRejectedException(Reason reason) {
        super(null, null, false, false);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
