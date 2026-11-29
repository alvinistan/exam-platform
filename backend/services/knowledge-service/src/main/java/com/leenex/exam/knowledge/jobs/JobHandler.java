package com.leenex.exam.knowledge.jobs;

/**
 * Does the work for one job type (for example document processing or question generation, in later phases).
 * Handlers are Spring beans; the worker finds them by {@link #type()}.
 *
 * <p>A handler must be safe to run again for the same job: a job is retried after a failure, and after a crash a
 * job whose lease ran out is run again from the start. Use the job ID or idempotency key when writing results.
 */
public interface JobHandler {

    /** The job type this handler runs, e.g. {@code DOCUMENT_PROCESSING}. Upper case, digits and underscores. */
    String type();

    /**
     * Runs the job. Return the result as JSON text (or null). Throw {@link PermanentJobFailure} for a failure that a
     * retry can't fix (bad input); any other exception is retried until {@code maxAttempts} is used up.
     */
    String run(JobContext context) throws Exception;

    /**
     * Called once when a job of this type ends without succeeding: FAILED (no attempts left, a permanent failure, or
     * its worker stopped too often) or CANCELLED. Use it to update whatever the job was working on. It must not
     * throw; problems are logged and ignored.
     */
    default void onGaveUp(java.util.UUID jobId, String payload, Job.Status status, String error) {
    }
}
