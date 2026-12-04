package tn.supcom.eburseal.api;

import jakarta.annotation.security.PermitAll;
import jakarta.inject.Inject;
import jakarta.json.Json;
import jakarta.json.JsonConfig;
import jakarta.json.JsonException;
import jakarta.json.JsonObject;
import jakarta.json.JsonReader;
import jakarta.json.JsonReaderFactory;
import jakarta.json.JsonString;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.CacheControl;
import jakarta.ws.rs.core.Context;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import tn.supcom.eburseal.audit.AuditEventType;
import tn.supcom.eburseal.audit.AuditLog;
import tn.supcom.eburseal.audit.AuditOutcome;
import tn.supcom.eburseal.security.AuthKeys;
import tn.supcom.eburseal.security.LoginThrottle;
import tn.supcom.eburseal.security.UserDirectory;

import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Map;
import java.util.Optional;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/**
 * Login: exchanges a login and a password for a short-lived access token.
 *
 * <p>The password field carries SHA3-224(password) computed by the client (56 lowercase hex
 * characters), so the clear password never travels nor reaches server logs. The server
 * then applies Argon2id to that value: the client hash alone is not enough to protect a
 * stolen database.
 *
 * <p>Anti-enumeration: unknown login and wrong password give the same 401, in about the
 * same time (a dummy Argon2id verification is run for unknown logins).
 */
@Path("/auth")
@PermitAll
public class AuthResource {

    private static final Logger LOG = Logger.getLogger(AuthResource.class.getName());
    private static final Pattern LOGIN = Pattern.compile("[A-Za-z0-9._@-]{1,64}");
    private static final Pattern CLIENT_HASH = Pattern.compile("[0-9a-f]{56}");
    /** DoS guard: a login request is about a hundred bytes. */
    private static final int MAX_BODY_CHARS = 1024;
    private static final JsonReaderFactory STRICT_JSON =
            Json.createReaderFactory(Map.of(JsonConfig.KEY_STRATEGY, JsonConfig.KeyStrategy.NONE));

    @Inject
    AuthKeys keys;

    @Inject
    UserDirectory users;

    @Inject
    LoginThrottle throttle;

    @Inject
    AuditLog audit;

    @Context
    HttpServletRequest http;

    @POST
    @Path("/login")
    @Consumes(MediaType.APPLICATION_JSON)
    @Produces(MediaType.APPLICATION_JSON)
    public Response login(String body) {
        Optional<String[]> credentials = parse(body);
        if (credentials.isEmpty()) {
            return problem(Response.Status.BAD_REQUEST);
        }
        String login = credentials.get()[0];
        byte[] password = credentials.get()[1].getBytes(StandardCharsets.US_ASCII);
        String client = http == null ? "unknown" : http.getRemoteAddr();
        // Decoy accounts: names an attacker tries first, that never exist in EburSeal. The
        // answer stays the normal one (401); the intrusion detector reacts at the first try.
        if (DECOY_LOGINS.contains(login.toLowerCase(java.util.Locale.ROOT)) && users.find(login).isEmpty()) {
            audit.tryRecord(AuditEventType.DECOY_TOUCHED, AuditOutcome.DENIED,
                    login.toLowerCase(java.util.Locale.ROOT), "login", http);
        }

        if (throttle.isBlocked(login, client)) {
            audit.tryRecord(AuditEventType.LOGIN_THROTTLED, AuditOutcome.DENIED, actor(login), null, http);
            return builder(Response.Status.TOO_MANY_REQUESTS)
                    .header("Retry-After", throttle.retryAfter().toSeconds()).build();
        }

        Optional<UserDirectory.Account> account = users.find(login);
        boolean valid;
        if (account.isPresent()) {
            valid = keys.hasher().verify(password, account.get().passwordHash());
        } else {
            keys.hasher().verifyDummy(password);   // same cost: response time does not reveal accounts
            valid = false;
        }
        if (!valid) {
            throttle.recordFailure(login, client);
            // C1: the audit log keeps the account (or a pseudonym of an unknown name), never the
            // password; the plain server log keeps nothing (no CRLF injection possible).
            audit.tryRecord(AuditEventType.LOGIN_FAILURE, AuditOutcome.FAILURE, actor(login), null, http);
            LOG.info("Login refused");
            return problem(Response.Status.UNAUTHORIZED);
        }

        throttle.recordSuccess(login);
        // Fail-closed: no token is issued if the login cannot be audited.
        audit.record(AuditEventType.LOGIN_SUCCESS, AuditOutcome.SUCCESS, login, null, http);
        try {
            UserDirectory.Account a = account.get();
            String token = keys.tokens().issue(a.login(), a.role(), a.institution());
            CacheControl noStore = new CacheControl();
            noStore.setNoStore(true);
            return Response.ok(Map.of(
                            "access_token", token,
                            "token_type", "Bearer",
                            "expires_in", AuthKeys.TOKEN_TTL.toSeconds()))
                    .cacheControl(noStore).build();
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            LOG.warning("Token issuance failed");
            return problem(Response.Status.INTERNAL_SERVER_ERROR);
        }
    }

    /** Decoy account names: never real accounts (enforced by deploy/db/accounts.sql, account_login_not_decoy). */
    static final java.util.Set<String> DECOY_LOGINS =
            java.util.Set.of("admin", "administrator", "root", "test", "eburseal");

    /** Actor of a login attempt: the account if it exists, else a pseudonym of the typed name. */
    private String actor(String login) {
        return users.find(login).isPresent() ? login : audit.unknownLogin(login);
    }

    /** {"login": "...", "password": "<56 hex>"}; anything else is a 400, never an exception. */
    static Optional<String[]> parse(String body) {
        if (body == null || body.length() > MAX_BODY_CHARS) {
            return Optional.empty();
        }
        try (JsonReader reader = STRICT_JSON.createReader(new StringReader(body))) {
            JsonObject json = reader.readObject();
            if (json.size() != 2
                    || !(json.get("login") instanceof JsonString login)
                    || !(json.get("password") instanceof JsonString password)
                    || !LOGIN.matcher(login.getString()).matches()
                    || !CLIENT_HASH.matcher(password.getString()).matches()) {
                return Optional.empty();
            }
            return Optional.of(new String[] {login.getString(), password.getString()});
        } catch (JsonException | IllegalStateException e) {
            return Optional.empty();
        }
    }

    private static Response problem(Response.Status status) {
        return builder(status).build();
    }

    private static Response.ResponseBuilder builder(Response.Status status) {
        return Response.status(status.getStatusCode())
                .type("application/problem+json")
                .entity("{\"type\":\"about:blank\",\"title\":\"" + status.getReasonPhrase()
                        + "\",\"status\":" + status.getStatusCode() + "}");
    }
}
