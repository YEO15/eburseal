package tn.supcom.eburseal.ids;

import org.junit.jupiter.api.Test;
import tn.supcom.eburseal.audit.AuditEventType;
import tn.supcom.eburseal.audit.AuditOutcome;
import tn.supcom.eburseal.audit.AuditRecord;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class DetectorTest {

    private static final String CLIENT_A = "a".repeat(64);
    private static final String CLIENT_B = "b".repeat(64);
    private static final Instant T0 = Instant.parse("2026-11-29T20:00:00Z");

    private final Detector detector = new Detector();

    private static AuditRecord event(AuditEventType type, AuditOutcome outcome, String actor, String client) {
        return new AuditRecord(1, T0, type, outcome, actor, client, UUID.randomUUID(), null,
                AuditRecord.GENESIS, null);
    }

    /** Feeds n identical events, one second apart; returns the alerts of the last one. */
    private List<Detector.Alert> feed(int n, AuditRecord e) {
        List<Detector.Alert> last = List.of();
        for (int i = 0; i < n; i++) {
            last = detector.observe(e, T0.plusSeconds(i));
        }
        return last;
    }

    @Test
    void bruteForceFiresAtTheThresholdNotBefore() {
        AuditRecord fail = event(AuditEventType.LOGIN_FAILURE, AuditOutcome.FAILURE, "h:x", CLIENT_A);
        assertTrue(feed(9, fail).isEmpty());                                   // 9 < 10
        List<Detector.Alert> alerts = detector.observe(fail, T0.plusSeconds(9));
        assertEquals(List.of(new Detector.Alert(DetectionPoint.AE2_BRUTE_FORCE, "c:" + CLIENT_A)), alerts);
    }

    @Test
    void oldEventsLeaveTheWindow() {
        AuditRecord fail = event(AuditEventType.LOGIN_FAILURE, AuditOutcome.FAILURE, "h:x", CLIENT_A);
        for (int i = 0; i < 9; i++) {                                           // 9 failures, 1 per minute
            assertTrue(detector.observe(fail, T0.plus(Duration.ofMinutes(i))).isEmpty());
        }
        // 10th one, but the first ones are older than 5 minutes: a slow honest user is not flagged
        assertTrue(detector.observe(fail, T0.plus(Duration.ofMinutes(9))).isEmpty());
    }

    @Test
    void countersArePerClient() {
        AuditRecord a = event(AuditEventType.LOGIN_FAILURE, AuditOutcome.FAILURE, "h:x", CLIENT_A);
        AuditRecord b = event(AuditEventType.LOGIN_FAILURE, AuditOutcome.FAILURE, "h:x", CLIENT_B);
        for (int i = 0; i < 5; i++) {
            assertTrue(detector.observe(a, T0.plusSeconds(i)).isEmpty());
            assertTrue(detector.observe(b, T0.plusSeconds(i)).isEmpty());
        }
    }

    @Test
    void oneAlertPerThresholdCrossing() {
        AuditRecord forged = event(AuditEventType.TOKEN_REJECTED, AuditOutcome.DENIED, "anonymous", CLIENT_A);
        assertEquals(1, feed(3, forged).size());
        assertTrue(detector.observe(forged, T0.plusSeconds(3)).isEmpty());    // counter was reset
    }

    @Test
    void registryEnumerationIsCountedPerClientAndOnlyForMisses() {
        AuditRecord miss = event(AuditEventType.REGISTRY_LOOKUP, AuditOutcome.FAILURE, "anonymous", CLIENT_A);
        AuditRecord hit = event(AuditEventType.REGISTRY_LOOKUP, AuditOutcome.SUCCESS, "anonymous", CLIENT_A);
        assertTrue(feed(30, hit).isEmpty());                                  // honest QR scans
        assertTrue(feed(9, miss).isEmpty());
        List<Detector.Alert> alerts = detector.observe(miss, T0.plusSeconds(9));
        assertEquals(List.of(new Detector.Alert(DetectionPoint.ENUM_REGISTRY, "c:" + CLIENT_A)), alerts);
    }

    @Test
    void idorIsCountedPerAccountAndOnlyForRefusals() {
        AuditRecord denied = event(AuditEventType.DIPLOMA_READ, AuditOutcome.DENIED, "ci-esatic", CLIENT_A);
        AuditRecord allowed = event(AuditEventType.DIPLOMA_READ, AuditOutcome.SUCCESS, "ci-esatic", CLIENT_A);
        assertTrue(feed(20, allowed).isEmpty());                              // honest downloads
        List<Detector.Alert> alerts = feed(3, denied);
        assertEquals(DetectionPoint.ACE3_IDOR, alerts.get(0).point());
        assertEquals("a:ci-esatic", alerts.get(0).key());
    }

    @Test
    void perAccountPointsIgnoreAnonymousRequests() {
        AuditRecord anon = event(AuditEventType.ACCESS_DENIED, AuditOutcome.DENIED, "anonymous", CLIENT_A);
        assertTrue(feed(50, anon).isEmpty());
    }

    @Test
    void oneDecoyIsEnough() {
        AuditRecord decoy = event(AuditEventType.DECOY_TOUCHED, AuditOutcome.DENIED, "admin", CLIENT_A);
        assertEquals(DetectionPoint.HT_DECOY, detector.observe(decoy, T0).get(0).point());
    }

    @Test
    void forgedDiplomasButNotAuthenticOnes() {
        AuditRecord ok = event(AuditEventType.DIPLOMA_VERIFIED, AuditOutcome.SUCCESS, "anonymous", CLIENT_A);
        AuditRecord forged = event(AuditEventType.DIPLOMA_VERIFIED, AuditOutcome.FAILURE, "anonymous", CLIENT_A);
        assertTrue(feed(100, ok).isEmpty());                                  // a busy employer
        assertEquals(DetectionPoint.FRAUD_FORGED_DIPLOMAS, feed(5, forged).get(0).point());
    }

    @Test
    void inconclusiveVerificationsAreNotFraudButABulkOfThemIs() {
        AuditRecord undetermined = event(AuditEventType.DIPLOMA_UNDETERMINED, AuditOutcome.FAILURE, "anonymous", CLIENT_A);
        // A misconfigured server: an employer checking a few diplomas is never a suspect.
        assertTrue(feed(19, undetermined).isEmpty());
        // Invented key ids in bulk, to avoid the FORGED counter: caught by its own point.
        assertEquals(DetectionPoint.FRAUD_UNVERIFIABLE_DIPLOMAS, feed(1, undetermined).get(0).point());
    }

    @Test
    void blocksExpire() {
        detector.block("c:" + CLIENT_A, T0, Duration.ofSeconds(900));
        assertTrue(detector.isBlocked(CLIENT_A, null, T0.plusSeconds(899)));
        assertFalse(detector.isBlocked(CLIENT_B, null, T0.plusSeconds(1)));  // other clients unaffected
        assertFalse(detector.isBlocked(CLIENT_A, null, T0.plusSeconds(900)));
    }

    @Test
    void accountBlockFollowsTheAccountFromAnyAddress() {
        detector.block("a:ci-esatic", T0, Duration.ofMinutes(15));
        assertTrue(detector.isBlocked(CLIENT_B, "ci-esatic", T0.plusSeconds(1)));
        assertFalse(detector.isBlocked(CLIENT_B, "ci-issuer", T0.plusSeconds(1)));
    }

    @Test
    void memoryStaysBoundedWhateverTheAttacker() {
        for (int i = 0; i < Detector.MAX_KEYS + 500; i++) {
            String client = String.format("%064x", i);
            detector.observe(event(AuditEventType.LOGIN_FAILURE, AuditOutcome.FAILURE, "h:x", client), T0);
            detector.block("c:" + client, T0, Duration.ofMinutes(1));
        }
        // no OutOfMemoryError and the oldest entries were dropped
        assertFalse(detector.isBlocked(String.format("%064x", 0), null, T0));
        assertTrue(detector.isBlocked(String.format("%064x", Detector.MAX_KEYS + 499), null, T0));
    }

    @Test
    void resetForgetsEverything() {
        detector.block("c:" + CLIENT_A, T0, Duration.ofMinutes(15));
        detector.reset();
        assertFalse(detector.isBlocked(CLIENT_A, null, T0));
    }

    @Test
    void blockDurationSettingIsBounded() {
        String saved = System.getProperty(IntrusionDetector.BLOCK_PROPERTY);
        try {
            System.setProperty(IntrusionDetector.BLOCK_PROPERTY, "5");
            assertEquals(Duration.ofSeconds(5), IntrusionDetector.blockDuration());
            System.setProperty(IntrusionDetector.BLOCK_PROPERTY, "0");
            assertEquals(Duration.ofSeconds(1), IntrusionDetector.blockDuration());
            System.setProperty(IntrusionDetector.BLOCK_PROPERTY, "not a number");
            assertEquals(Duration.ofSeconds(IntrusionDetector.DEFAULT_BLOCK_SECONDS), IntrusionDetector.blockDuration());
        } finally {
            if (saved == null) System.clearProperty(IntrusionDetector.BLOCK_PROPERTY);
            else System.setProperty(IntrusionDetector.BLOCK_PROPERTY, saved);
        }
    }
}
