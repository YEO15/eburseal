package tn.supcom.eburseal.audit;

/**
 * C1: an audit entry could not be stored. Carries no message: the details are already in
 * the server log under the request's correlation id; the client gets a plain 500.
 */
public class AuditUnavailableException extends RuntimeException {
    public AuditUnavailableException() {
        super(null, null, false, false);   // no stack trace kept: nothing to leak, nothing to log twice
    }
}
