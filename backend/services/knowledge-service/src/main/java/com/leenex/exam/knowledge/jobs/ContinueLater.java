package com.leenex.exam.knowledge.jobs;

import java.time.Duration;

/**
 * Thrown by a handler that is waiting for other jobs (for example the book autopilot waiting for its writing jobs):
 * the job goes back to the queue to run again after {@code delay}. It isn't a failure, so it doesn't use up an
 * attempt; progress already saved stays.
 */
public final class ContinueLater extends RuntimeException {

    private final transient Duration delay;

    public ContinueLater(Duration delay) {
        super(null, null, false, false);
        this.delay = delay;
    }

    public Duration delay() {
        return delay;
    }
}
