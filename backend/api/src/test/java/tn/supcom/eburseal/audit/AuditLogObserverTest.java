package tn.supcom.eburseal.audit;

import jakarta.enterprise.event.Event;
import jakarta.enterprise.event.NotificationOptions;
import jakarta.enterprise.util.TypeLiteral;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tn.supcom.eburseal.security.SigningKeys;

import java.lang.annotation.Annotation;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletionStage;

import static org.junit.jupiter.api.Assertions.*;

/** An observer of the audit log (the intrusion detector) can never break recording. */
class AuditLogObserverTest {

    private final List<AuditRecord> stored = new ArrayList<>();
    private AuditLog log;

    @BeforeEach
    void setUp() {
        System.setProperty(SigningKeys.MODE_PROPERTY, SigningKeys.EPHEMERAL);
        log = new AuditLog();
        log.store = new AuditStore() {
            @Override
            public void append(AuditRecord sealed) {
                stored.add(sealed);
            }

            @Override
            public Optional<AuditRecord> head() {
                return stored.isEmpty() ? Optional.empty() : Optional.of(stored.getLast());
            }
        };
        log.recorded = new FailingEvent();
        log.init();
    }

    @AfterEach
    void tearDown() {
        System.clearProperty(SigningKeys.MODE_PROPERTY);
    }

    @Test
    void failingObserverDoesNotFailRecord() {
        assertDoesNotThrow(() -> log.record(AuditEventType.LOGIN_SUCCESS, AuditOutcome.SUCCESS, "ci-issuer", null, null));
        assertDoesNotThrow(() -> log.tryRecord(AuditEventType.ACCESS_DENIED, AuditOutcome.DENIED, "anonymous", null, null));
        assertEquals(2, stored.size());                  // both entries stored and chained
        assertEquals(stored.get(0).hmac(), stored.get(1).prevHmac());
    }

    /** An Event whose observer always throws (simulates a bug in the detector). */
    private static final class FailingEvent implements Event<AuditRecord> {
        @Override
        public void fire(AuditRecord event) {
            throw new IllegalStateException("detector bug");
        }

        @Override
        public <U extends AuditRecord> CompletionStage<U> fireAsync(U event) {
            throw new UnsupportedOperationException();
        }

        @Override
        public <U extends AuditRecord> CompletionStage<U> fireAsync(U event, NotificationOptions options) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Event<AuditRecord> select(Annotation... qualifiers) {
            return this;
        }

        @Override
        public <U extends AuditRecord> Event<U> select(Class<U> subtype, Annotation... qualifiers) {
            throw new UnsupportedOperationException();
        }

        @Override
        public <U extends AuditRecord> Event<U> select(TypeLiteral<U> subtype, Annotation... qualifiers) {
            throw new UnsupportedOperationException();
        }
    }
}
