package tn.supcom.eburseal.imaging;

import jakarta.annotation.PostConstruct;
import jakarta.annotation.Resource;
import jakarta.enterprise.concurrent.ManagedExecutorService;
import jakarta.enterprise.context.ApplicationScoped;
import java.io.IOException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Runs image work with three bounds (task 27):
 * <ol>
 *   <li><b>concurrency</b>: at most {@code eburseal.imaging.concurrency} jobs at a time
 *       (default 2: one rendered page may take about 500 MB);</li>
 *   <li><b>wait</b>: a caller waits at most {@code eburseal.imaging.wait.seconds} for a slot
 *       (default 5), then gets BUSY (503 + Retry-After) instead of queueing without end;</li>
 *   <li><b>time</b>: a job running longer than {@code eburseal.imaging.timeout.seconds}
 *       (default 30) is cancelled (interrupted) and answered TIMEOUT (400).</li>
 * </ol>
 * The slot is released by the job itself when it really ends, not when the caller gives up:
 * a job that ignores interruption (PDFBox while rendering) keeps its slot until it finishes,
 * so even runaway work can never exceed the concurrency bound.
 *
 * <p>Use (tasks 9 and 10): inject it and wrap every expensive step, nothing else:
 * <pre>{@code
 * @Inject BoundedImaging imaging;
 * DocumentImage page = imaging.run(() -> PdfRasterizer.firstPage(pdf));
 * SealedDocument sealed = imaging.run(() -> engine.seal(page, diploma, copyId, keys));
 * }</pre>
 * A rejection needs no handling in the resource: {@link ImagingRejectedMapper} answers it.
 */
@ApplicationScoped
public class BoundedImaging {

    private static final Logger LOG = Logger.getLogger(BoundedImaging.class.getName());

    public static final String CONCURRENCY_PROPERTY = "eburseal.imaging.concurrency";
    public static final String TIMEOUT_PROPERTY = "eburseal.imaging.timeout.seconds";
    public static final String WAIT_PROPERTY = "eburseal.imaging.wait.seconds";

    /** Seconds suggested to a client turned away because every slot was taken. */
    public static final int RETRY_AFTER_SECONDS = 10;

    @Resource(lookup = "java:comp/DefaultManagedExecutorService")
    ManagedExecutorService managed;

    private ExecutorService executor;
    private Semaphore slots;
    private long timeoutSeconds;
    private long waitSeconds;

    /** CDI. */
    public BoundedImaging() {
    }

    /** Tests: an explicit executor and bounds. */
    BoundedImaging(ExecutorService executor, int concurrency, long timeoutSeconds, long waitSeconds) {
        configure(executor, concurrency, timeoutSeconds, waitSeconds);
    }

    @PostConstruct
    void init() {
        configure(managed,
                (int) setting(CONCURRENCY_PROPERTY, 2, 1, 8),
                setting(TIMEOUT_PROPERTY, 30, 5, 120),
                setting(WAIT_PROPERTY, 5, 0, 30));
    }

    private void configure(ExecutorService executor, int concurrency, long timeoutSeconds, long waitSeconds) {
        this.executor = executor;
        this.slots = new Semaphore(concurrency, true);       // fair: first come, first served
        this.timeoutSeconds = timeoutSeconds;
        this.waitSeconds = waitSeconds;
        LOG.info("Image work bounded: " + concurrency + " at a time, " + timeoutSeconds + " s each, wait "
                + waitSeconds + " s");
    }

    /** Free slots right now (monitoring and tests). */
    public int availableSlots() {
        return slots.availablePermits();
    }

    /**
     * Runs {@code task} within the bounds and returns its result.
     *
     * @throws ImagingRejectedException BUSY, TIMEOUT or REFUSED (see the reasons)
     */
    public <T> T run(ImagingTask<T> task) {
        boolean acquired;
        try {
            acquired = slots.tryAcquire(waitSeconds, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw rejected(ImagingRejectedException.Reason.BUSY);
        }
        if (!acquired) {
            throw rejected(ImagingRejectedException.Reason.BUSY);
        }
        Future<T> future;
        try {
            future = executor.submit(() -> {
                try {
                    return task.call();
                } finally {
                    slots.release();                          // when the work REALLY ends
                }
            });
        } catch (RejectedExecutionException e) {
            slots.release();
            throw rejected(ImagingRejectedException.Reason.BUSY);
        }
        try {
            return future.get(timeoutSeconds, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);                              // interrupts the worker thread
            throw rejected(ImagingRejectedException.Reason.TIMEOUT);
        } catch (InterruptedException e) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw rejected(ImagingRejectedException.Reason.BUSY);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof IllegalArgumentException || cause instanceof IOException) {
                throw rejected(ImagingRejectedException.Reason.REFUSED);
            }
            if (cause instanceof InterruptedException) {
                throw rejected(ImagingRejectedException.Reason.TIMEOUT);
            }
            if (cause instanceof Error error) {
                throw error;                                  // OutOfMemoryError... never hidden
            }
            if (cause instanceof RuntimeException runtime) {
                throw runtime;                                // a bug: generic 500 with correlation id
            }
            throw new IllegalStateException("image work failed", cause);
        }
    }

    private static ImagingRejectedException rejected(ImagingRejectedException.Reason reason) {
        LOG.info("Image work rejected: " + reason);
        return new ImagingRejectedException(reason);
    }

    private static long setting(String property, long fallback, long min, long max) {
        String value = System.getProperty(property);
        if (value == null) {
            return fallback;
        }
        try {
            long parsed = Long.parseLong(value.trim());
            if (parsed >= min && parsed <= max) {
                return parsed;
            }
        } catch (NumberFormatException e) {
            // reported below
        }
        LOG.log(Level.WARNING, "Invalid {0} (allowed {1} to {2}): default {3} used",
                new Object[] {property, min, max, fallback});
        return fallback;
    }
}
