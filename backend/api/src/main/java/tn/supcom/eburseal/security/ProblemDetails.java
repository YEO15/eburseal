package tn.supcom.eburseal.security;

import jakarta.ws.rs.core.Response;

import java.util.regex.Pattern;

/**
 * RFC 9457 problem bodies (C2). Built from FIXED fields only: never an exception message,
 * a class name or a stack trace, so nothing internal can reach the client.
 */
public final class ProblemDetails {

    private static final Pattern CORRELATION_ID =
            Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}");

    private ProblemDetails() {
    }

    /** Problem body for an error status; correlationId is optional (null = none). */
    public static String body(int status, String correlationId) {
        if (status < 400 || status > 599) {
            throw new IllegalArgumentException("not an error status");
        }
        StringBuilder json = new StringBuilder("{\"type\":\"about:blank\",\"title\":\"")
                .append(title(status)).append("\",\"status\":").append(status);
        if (correlationId != null) {
            if (!CORRELATION_ID.matcher(correlationId).matches()) {
                throw new IllegalArgumentException("invalid correlation id");
            }
            json.append(",\"correlationId\":\"").append(correlationId).append('"');
        }
        return json.append('}').toString();
    }

    /** Standard reason phrase (fixed text), or a generic one for an unusual status. */
    static String title(int status) {
        Response.Status known = Response.Status.fromStatusCode(status);
        if (known != null) {
            return known.getReasonPhrase();
        }
        return status < 500 ? "Client Error" : "Server Error";
    }
}