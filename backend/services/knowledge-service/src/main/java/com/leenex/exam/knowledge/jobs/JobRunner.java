package com.leenex.exam.knowledge.jobs;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Takes queued jobs and runs them on virtual threads, at most {@code knowledge.jobs.concurrency} at a time.
 *
 * <p>Outcomes: the handler returns → SUCCEEDED (or CANCELLED if a cancel was requested meanwhile);
 * {@link PermanentJobFailure} or an unknown job type → FAILED; any other exception → queued again after a growing
 * wait, until {@code max_attempts} runs are used up → FAILED. A worker that dies mid-job leaves an expired lease,
 * which {@link JobStore#recoverExpiredLeases()} turns back into a queued job.
 */
@Component
public class JobRunner implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(JobRunner.class);
    private static final int MAX_ERROR_LENGTH = 2000;

    private final JobStore store;
    private final JobProperties properties;
    private final Map<String, JobHandler> handlers;
    private final Semaphore slots;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final String workerId = "knowledge-" + UUID.randomUUID();

    public JobRunner(JobStore store, JobProperties properties, ObjectProvider<JobHandler> handlers) {
        this.store = store;
        this.properties = properties;
        this.handlers = handlers.orderedStream().collect(Collectors.toUnmodifiableMap(JobHandler::type, Function.identity()));
        this.slots = new Semaphore(properties.concurrency());
    }

    /** The name this instance claims jobs under; only the holder of a job can finish it. */
    String workerId() {
        return workerId;
    }

    /** The job types this instance can run. */
    public Set<String> types() {
        return handlers.keySet();
    }

    @Scheduled(fixedDelayString = "${knowledge.jobs.poll-interval:5s}", initialDelayString = "${knowledge.jobs.initial-delay:10s}")
    public void poll() {
        if (!properties.enabled()) {
            return;
        }
        try {
            int recovered = store.recoverExpiredLeases();
            if (recovered > 0) {
                log.warn("Recovered {} job(s) whose worker stopped before finishing", recovered);
            }
            runAvailable();
        } catch (RuntimeException e) {
            // The database may be briefly unavailable; the next poll tries again.
            log.warn("Job poll failed: {}", e.toString());
        }
    }

    /** Claims as many jobs as there are free slots and starts them. Returns how many were started. */
    int runAvailable() {
        int free = slots.drainPermits();
        List<Job> claimed;
        try {
            claimed = store.claim(workerId, free);
        } catch (RuntimeException e) {
            slots.release(free);
            throw e;
        }
        slots.release(free - claimed.size());
        for (Job job : claimed) {
            executor.execute(() -> {
                try {
                    execute(job);
                } finally {
                    slots.release();
                }
            });
        }
        return claimed.size();
    }

    /** Runs one claimed job to an outcome. Package-private for tests. */
    void execute(Job job) {
        JobHandler handler = handlers.get(job.type());
        if (handler == null) {
            store.finish(job.id(), workerId, Job.Status.FAILED, null, "No handler for job type " + job.type() + ".");
            return;
        }
        JobContext context = new JobContext(job, store, workerId);
        try {
            String result = handler.run(context);
            Job.Status outcome = context.cancelRequested() ? Job.Status.CANCELLED : Job.Status.SUCCEEDED;
            if (!store.finish(job.id(), workerId, outcome, result, null)) {
                log.warn("Job {} finished but this worker no longer held it; result discarded", job.id());
            }
        } catch (JobContext.LostLease e) {
            log.warn("Job {} was taken over by another worker; stopped", job.id());
        } catch (PermanentJobFailure e) {
            store.finish(job.id(), workerId, Job.Status.FAILED, null, safe(e.getMessage()));
        } catch (Exception e) {
            String error = safe(e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + e.getMessage()));
            if (context.cancelRequested()) {
                store.finish(job.id(), workerId, Job.Status.CANCELLED, null, error);
            } else if (job.attempts() >= job.maxAttempts()) {
                store.finish(job.id(), workerId, Job.Status.FAILED, null, error);
            } else {
                store.retryLater(job.id(), workerId, error, properties.backoffAfter(job.attempts()));
            }
            log.warn("Job {} ({}) attempt {} of {} failed: {}", job.id(), job.type(), job.attempts(), job.maxAttempts(),
                    error);
        }
    }

    private static String safe(String message) {
        String m = message == null || message.isBlank() ? "The job failed." : message.strip();
        return m.length() > MAX_ERROR_LENGTH ? m.substring(0, MAX_ERROR_LENGTH - 1) + "…" : m;
    }

    @Override
    public void destroy() throws InterruptedException {
        executor.shutdown();
        if (!executor.awaitTermination(15, TimeUnit.SECONDS)) {
            // Unfinished jobs keep their lease; after it runs out another instance picks them up again.
            executor.shutdownNow();
        }
    }
}
