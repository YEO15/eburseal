package tn.supcom.eburseal.imaging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Task 27: the three bounds hold, including for work that ignores interruption. */
class BoundedImagingTest {

    private final ExecutorService pool = Executors.newCachedThreadPool();
    private final ExecutorService callers = Executors.newCachedThreadPool();

    @AfterEach
    void stop() {
        pool.shutdownNow();
        callers.shutdownNow();
    }

    private static ImagingRejectedException.Reason reason(Runnable call) {
        return assertThrows(ImagingRejectedException.class, call::run).reason();
    }

    @Test
    void returnsTheResultOfTheWork() {
        assertEquals(42, new BoundedImaging(pool, 2, 5, 1).<Integer>run(() -> 42));
    }

    @Test
    void neverRunsMoreJobsAtOnceThanAllowed() throws Exception {
        BoundedImaging imaging = new BoundedImaging(pool, 2, 10, 10);
        AtomicInteger running = new AtomicInteger();
        AtomicInteger peak = new AtomicInteger();
        List<CompletableFuture<Integer>> calls = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            calls.add(CompletableFuture.supplyAsync(() -> imaging.run(() -> {
                peak.accumulateAndGet(running.incrementAndGet(), Math::max);
                Thread.sleep(100);
                running.decrementAndGet();
                return 1;
            }), callers));
        }
        int done = 0;
        for (CompletableFuture<Integer> call : calls) {
            done += call.get(20, TimeUnit.SECONDS);
        }
        assertEquals(10, done);
        assertEquals(2, peak.get());
        assertEquals(2, imaging.availableSlots());
    }

    @Test
    void turnsCallersAwayWhenEverySlotIsTaken() throws Exception {
        BoundedImaging imaging = new BoundedImaging(pool, 1, 10, 0);
        CompletableFuture<Integer> busy = CompletableFuture.supplyAsync(() -> imaging.run(() -> {
            Thread.sleep(1000);
            return 1;
        }), callers);
        Thread.sleep(200);
        assertEquals(ImagingRejectedException.Reason.BUSY, reason(() -> imaging.run(() -> 2)));
        assertEquals(1, busy.get(5, TimeUnit.SECONDS));
    }

    @Test
    void stopsAJobThatTakesTooLong() throws Exception {
        BoundedImaging imaging = new BoundedImaging(pool, 1, 1, 0);
        long start = System.nanoTime();
        assertEquals(ImagingRejectedException.Reason.TIMEOUT, reason(() -> imaging.run(() -> {
            Thread.sleep(60_000);                         // interruptible: stops at once
            return 1;
        })));
        assertTrue(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start) < 3000);
        Thread.sleep(200);
        assertEquals(1, imaging.availableSlots(), "the interrupted job gave its slot back");
    }

    @Test
    void aJobIgnoringInterruptionKeepsItsSlotUntilItReallyEnds() throws Exception {
        BoundedImaging imaging = new BoundedImaging(pool, 1, 1, 0);
        assertEquals(ImagingRejectedException.Reason.TIMEOUT, reason(() -> imaging.run(() -> {
            long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
            while (System.nanoTime() < end) {
                Thread.onSpinWait();                      // like PDFBox rendering: no interruption check
            }
            return 1;
        })));
        // The caller gave up after 1 s, but the work still runs: no new job may start.
        assertEquals(ImagingRejectedException.Reason.BUSY, reason(() -> imaging.run(() -> 2)));
        Thread.sleep(1500);
        assertEquals(2, imaging.<Integer>run(() -> 2), "slot back once the runaway work ended");
    }

    @Test
    void refusedInputBecomesRefusedAndBugsStayVisible() {
        BoundedImaging imaging = new BoundedImaging(pool, 1, 5, 1);
        assertEquals(ImagingRejectedException.Reason.REFUSED, reason(() -> imaging.run(() -> {
            throw new IllegalArgumentException("page size out of bounds");
        })));
        assertEquals(ImagingRejectedException.Reason.REFUSED, reason(() -> imaging.run(() -> {
            throw new IOException("not a PDF");
        })));
        assertThrows(NullPointerException.class, () -> imaging.run(() -> {
            throw new NullPointerException();             // a bug: generic 500, never a 400
        }));
        assertThrows(StackOverflowError.class, () -> imaging.run(() -> {
            throw new StackOverflowError();                // an Error is never hidden
        }));
        assertEquals(1, imaging.availableSlots());
    }
}
