package com.leenex.exam.knowledge.jobs;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Background job settings ({@code knowledge.jobs.*} in application.yml).
 *
 * @param enabled      whether this instance runs jobs at all (an instance can serve the admin API only)
 * @param concurrency  jobs running at the same time on this instance
 * @param pollInterval how often the worker looks for queued jobs
 * @param lease        how long a running job may go without reporting progress before another worker may take it
 * @param retryBase    wait before the first retry; doubles for each further retry
 * @param maxBackoff   longest wait between retries
 */
@ConfigurationProperties("knowledge.jobs")
public record JobProperties(
        boolean enabled, int concurrency, Duration pollInterval, Duration lease, Duration retryBase, Duration maxBackoff) {

    public JobProperties {
        if (concurrency < 1 || concurrency > 32) {
            throw new IllegalArgumentException("knowledge.jobs.concurrency must be between 1 and 32");
        }
        if (lease == null || lease.toSeconds() < 30) {
            throw new IllegalArgumentException("knowledge.jobs.lease must be at least 30 seconds");
        }
        if (retryBase == null || retryBase.isNegative() || maxBackoff == null || maxBackoff.compareTo(retryBase) < 0) {
            throw new IllegalArgumentException("knowledge.jobs.retry-base must be >= 0 and max-backoff >= retry-base");
        }
    }

    /** Wait before the retry that follows attempt {@code attempt} (1-based): base, 2 x base, 4 x base, ... capped. */
    public Duration backoffAfter(int attempt) {
        int shift = Math.min(Math.max(attempt - 1, 0), 20);
        Duration wait = retryBase.multipliedBy(1L << shift);
        return wait.compareTo(maxBackoff) > 0 ? maxBackoff : wait;
    }
}
