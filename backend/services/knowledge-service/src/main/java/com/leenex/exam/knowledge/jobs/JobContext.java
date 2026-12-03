package com.leenex.exam.knowledge.jobs;

import java.util.UUID;

/** What a running handler can see and do: its job, progress reports (which also renew the lease) and cancellation. */
public final class JobContext {

    private final Job job;
    private final JobStore store;
    private final String workerId;
    private volatile boolean cancelRequested;

    JobContext(Job job, JobStore store, String workerId) {
        this.job = job;
        this.store = store;
        this.workerId = workerId;
        this.cancelRequested = job.cancelRequested();
    }

    public UUID jobId() {
        return job.id();
    }

    public String idempotencyKey() {
        return job.idempotencyKey();
    }

    /** The job's input as JSON text. */
    public String payload() {
        return job.payload();
    }

    /** 1 for the first run, 2 for the first retry, and so on. */
    public int attempt() {
        return job.attempts();
    }

    /**
     * Records progress (e.g. 40 of 360 questions) and renews the lease. Long jobs must call this regularly, at least
     * once per lease period. Also picks up a cancel request.
     *
     * @throws LostLease when another worker has taken the job over (this worker's lease ran out); stop at once
     */
    public void progress(int done, Integer total) {
        cancelRequested = store.progress(job.id(), workerId, done, total);
    }

    /** True once an administrator asked to cancel. Handlers should check it between steps and return early. */
    public boolean cancelRequested() {
        return cancelRequested;
    }

    /** Thrown when this worker no longer holds the job, so its results must not be saved. */
    public static class LostLease extends RuntimeException {
        public LostLease(UUID jobId) {
            super("Job " + jobId + " is no longer held by this worker");
        }
    }
}
