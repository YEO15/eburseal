package tn.supcom.eburseal.audit;

import jakarta.annotation.PostConstruct;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.context.Initialized;
import jakarta.enterprise.event.Event;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import jakarta.servlet.http.HttpServletRequest;
import tn.supcom.eburseal.iam.AccessClaims;
import tn.supcom.eburseal.security.BearerAuthenticationMechanism;

import java.time.Clock;
import java.time.Instant;
import java.util.logging.Logger;

/**
 * C1: tamper-evident, append-only audit log of security events.
 *
 * <p>Each entry records who (actor), what (type, target), the result, when (UTC), from where
 * (pseudonymised client) and the request's correlation id, and is sealed into the HMAC
 * chain (AuditChain). It is stored in PostgreSQL (audit_event) and copied as one JSON line
 * to the server log (second storage, used to detect a truncated tail).
 *
 * <p>Two ways to record:
 * <ul>
 *   <li>{@link #record}: fail-closed, for actions that must not happen unaudited (login,
 *       issuance, download): if the entry cannot be stored, the action is refused (500);</li>
 *   <li>{@link #tryRecord}: best effort, for refusals and public verifications: a refusal
 *       stays a refusal even if the database is down (the failure goes to the server log).</li>
 * </ul>
 * One writer at a time (synchronized): the chain is a single sequence. Single-server design;
 * a cluster would need a database sequence and a lock (stated limit).
 */
@ApplicationScoped
public class AuditLog {

    /** Actor of a request without a valid token. */
    public static final String ANONYMOUS = "anonymous";

    private static final Logger LOG = Logger.getLogger(AuditLog.class.getName());

    @Inject
    AuditStore store;

    /** Each stored entry is published (synchronously) to observers: the intrusion detector. */
    @Inject
    Event<AuditRecord> recorded;

    Clock clock = Clock.systemUTC();
    private AuditKeys keys;
    private AuditChain chain;

    private boolean headLoaded;
    private long lastSeq;
    private String lastHmac;

    @PostConstruct
    void init() {
        keys = AuditKeys.load();
        chain = keys.chain();
    }

    /** At startup: loads the key (fail-closed) and checks the whole chain. */
    void onStart(@Observes @Initialized(ApplicationScoped.class) Object event) {
        AuditChain.Verification v = verify();
        if (v.intact()) {
            LOG.info("Audit log intact (" + v.entries() + " entries)");
        } else {
            LOG.severe("AUDIT LOG INTEGRITY BROKEN at seq " + v.firstInvalidSeq() + " (" + v.entries() + " entries)");
        }
    }

    /** Records an event; throws AuditUnavailableException if it could not be stored. */
    public void record(AuditEventType type, AuditOutcome outcome, String actor, String target,
                       HttpServletRequest request) {
        AuditRecord sealed = append(type, outcome, actor, target, clientRefOf(request), CorrelationId.of(request));
        publish(sealed);
    }

    /**
     * Best-effort entry derived from another one (same actor, client and correlation id):
     * used by the intrusion detector to record its alert next to the event that caused it.
     */
    public void tryRecordFrom(AuditRecord cause, AuditEventType type, AuditOutcome outcome, String target) {
        try {
            publish(append(type, outcome, cause.actor(), target, cause.clientRef(), cause.correlationId()));
        } catch (AuditUnavailableException e) {
            // already reported to the server log by append()
        }
    }

    /** Pseudonymised client address of a request (the key used to block an attacker). */
    public String clientRefOf(HttpServletRequest request) {
        return request == null ? null : keys.pseudonym(request.getRemoteAddr());
    }

    /**
     * Observers run after the lock is released: they may record entries themselves. The entry
     * is already stored: a failing observer (a bug in the intrusion detector) must never turn
     * a recorded action into an error, so its exception stops here (type only in the log).
     */
    private void publish(AuditRecord sealed) {
        if (recorded == null) {
            return;
        }
        try {
            recorded.fire(sealed);
        } catch (RuntimeException e) {
            LOG.severe("Audit observer failed, correlationId=" + sealed.correlationId()
                    + " type=" + LogHygiene.neutralize(e.getClass().getName()));
        }
    }

    /** Same, but never throws: for refusals and public endpoints. */
    public void tryRecord(AuditEventType type, AuditOutcome outcome, String actor, String target,
                          HttpServletRequest request) {
        try {
            record(type, outcome, actor, target, request);
        } catch (AuditUnavailableException e) {
            // already reported to the server log by append()
        }
    }

    /** Full verification of the stored chain. */
    public AuditChain.Verification verify() {
        return store.verify(chain);
    }

    /**
     * Actor of a request: login of the verified token, else "anonymous". Never taken from the
     * request body nor from an unverified token.
     */
    public static String actorOf(HttpServletRequest request) {
        Object claims = request == null ? null : request.getAttribute(BearerAuthenticationMechanism.CLAIMS_ATTRIBUTE);
        return claims instanceof AccessClaims c ? c.subject() : ANONYMOUS;
    }

    /**
     * Actor of a login attempt on an account that does not exist: a pseudonym, never the
     * typed value (it may be a password typed in the wrong field). Repeated attempts on the
     * same name keep the same pseudonym, so a spraying attack remains visible.
     */
    public String unknownLogin(String typed) {
        return "h:" + keys.pseudonym(typed).substring(0, 32);
    }

    private synchronized AuditRecord append(AuditEventType type, AuditOutcome outcome, String actor, String target,
                                     String client, java.util.UUID correlationId) {
        try {
            if (!headLoaded) {
                AuditRecord head = store.head().orElse(null);
                lastSeq = head == null ? 0 : head.seq();
                lastHmac = head == null ? AuditRecord.GENESIS : head.hmac();
                headLoaded = true;
            }
            AuditRecord sealed = chain.seal(new AuditRecord(lastSeq + 1, Instant.now(clock), type, outcome,
                    actor, client, correlationId, target, lastHmac, null));
            store.append(sealed);
            lastSeq = sealed.seq();
            lastHmac = sealed.hmac();
            LOG.info(() -> "AUDIT " + json(sealed));
            return sealed;
        } catch (RuntimeException e) {
            headLoaded = false;                          // re-read the head from the database next time
            LOG.severe("AUDIT WRITE FAILED correlationId=" + correlationId + " type=" + type
                    + " cause=" + LogHygiene.neutralize(e.getClass().getName()));
            throw new AuditUnavailableException();
        }
    }

    /** One JSON line; every value is an enum, a number, a UUID or a whitelisted field. */
    static String json(AuditRecord r) {
        return "{\"seq\":" + r.seq()
                + ",\"time\":\"" + r.occurredAt() + '"'
                + ",\"type\":\"" + r.type() + '"'
                + ",\"outcome\":\"" + r.outcome() + '"'
                + ",\"actor\":\"" + r.actor() + '"'
                + (r.clientRef() == null ? "" : ",\"client\":\"" + r.clientRef().substring(0, 16) + '"')
                + ",\"correlationId\":\"" + r.correlationId() + '"'
                + (r.target() == null ? "" : ",\"target\":\"" + r.target() + '"')
                + ",\"hmac\":\"" + r.hmac() + "\"}";
    }
}
