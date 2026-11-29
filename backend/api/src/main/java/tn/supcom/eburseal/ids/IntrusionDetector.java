package tn.supcom.eburseal.ids;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import tn.supcom.eburseal.audit.AuditEventType;
import tn.supcom.eburseal.audit.AuditLog;
import tn.supcom.eburseal.audit.AuditOutcome;
import tn.supcom.eburseal.audit.AuditRecord;

import java.time.Clock;
import java.time.Duration;
import java.util.logging.Logger;

/**
 * Application-level intrusion detection and response (OWASP AppSensor approach).
 *
 * <p>Fed by every audit entry (AuditLog publishes them). When a detection point crosses its
 * threshold:
 * <ol>
 *   <li>an INTRUSION_DETECTED entry is written in the HMAC-chained audit log (target = point);</li>
 *   <li>an "INTRUSION" line goes to the server log (alerting, SIEM);</li>
 *   <li>in enforce mode, the client (and the account, for per-account points) is blocked:
 *       every request gets a 403 for {@value #DEFAULT_BLOCK_SECONDS} s by default.</li>
 * </ol>
 * Settings (system properties, read at each event, so they change without redeploying):
 * <ul>
 *   <li>{@value #MODE_PROPERTY}: "enforce" (default) or "monitor" (detect and record, never
 *       block). Changing the mode resets counters and blocks;</li>
 *   <li>{@value #BLOCK_PROPERTY}: block duration in seconds (1..86400).</li>
 * </ul>
 * Stated limits:
 * <ul>
 *   <li>clients behind one shared address (campus or operator NAT) are blocked together, hence
 *       a short block (5 min);</li>
 *   <li>IPv6: the key is the full address, but one subscriber usually owns a whole /64 and can
 *       rotate addresses inside it to escape the per-client counters (a /64 prefix key would
 *       fix it);</li>
 *   <li>state is in memory (one server, forgotten at restart).</li>
 * </ul>
 */
@ApplicationScoped
public class IntrusionDetector {

    public static final String MODE_PROPERTY = "eburseal.ids.mode";
    public static final String BLOCK_PROPERTY = "eburseal.ids.block.seconds";
    static final String MONITOR = "monitor";
    static final long DEFAULT_BLOCK_SECONDS = 300;

    private static final Logger LOG = Logger.getLogger(IntrusionDetector.class.getName());

    @Inject
    AuditLog audit;

    Clock clock = Clock.systemUTC();
    final Detector detector = new Detector();
    private volatile String lastMode;

    /** Called for every stored audit entry. */
    void onAudit(@Observes AuditRecord event) {
        if (event.type() == AuditEventType.INTRUSION_DETECTED) {
            return;                                      // never react to its own alerts
        }
        boolean enforce = enforcing();
        for (Detector.Alert alert : detector.observe(event, clock.instant())) {
            LOG.warning("INTRUSION point=" + alert.point() + " actor=" + event.actor()
                    + " client=" + (event.clientRef() == null ? "-" : event.clientRef().substring(0, 16))
                    + " correlationId=" + event.correlationId() + " action=" + (enforce ? "blocked" : "monitor"));
            audit.tryRecordFrom(event, AuditEventType.INTRUSION_DETECTED,
                    enforce ? AuditOutcome.DENIED : AuditOutcome.FAILURE, alert.point().name());
            if (enforce) {
                Duration duration = blockDuration();
                if (event.clientRef() != null) {
                    detector.block("c:" + event.clientRef(), clock.instant(), duration);
                }
                if (alert.point().key == DetectionPoint.Key.ACTOR) {
                    detector.block("a:" + event.actor(), clock.instant(), duration);
                }
            }
        }
    }

    /** True if requests from this client or this account must be refused now. */
    public boolean isBlocked(String clientRef, String actor) {
        if (!enforcing()) {
            return false;
        }
        String account = actor == null || AuditLog.ANONYMOUS.equals(actor) ? null : actor;
        return detector.isBlocked(clientRef, account, clock.instant());
    }

    private boolean enforcing() {
        String mode = MONITOR.equals(System.getProperty(MODE_PROPERTY)) ? MONITOR : "enforce";
        if (!mode.equals(lastMode)) {
            if (lastMode != null) {
                detector.reset();
                LOG.info("Intrusion detection mode: " + mode + " (counters and blocks reset)");
            }
            lastMode = mode;
        }
        return !MONITOR.equals(mode);
    }

    static Duration blockDuration() {
        try {
            long seconds = Long.parseLong(System.getProperty(BLOCK_PROPERTY, String.valueOf(DEFAULT_BLOCK_SECONDS)));
            return Duration.ofSeconds(Math.clamp(seconds, 1, 86_400));
        } catch (NumberFormatException e) {
            return Duration.ofSeconds(DEFAULT_BLOCK_SECONDS);   // unreadable setting: safe default
        }
    }
}
