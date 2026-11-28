package tn.supcom.eburseal.iam;

/**
 * A token was rejected. The message is for server logs only: callers must answer
 * the client with a generic 401, whatever the reason (no oracle for attackers).
 */
public final class InvalidTokenException extends Exception {

    public InvalidTokenException(String reason) {
        super(reason);
    }
}
