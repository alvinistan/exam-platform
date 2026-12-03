package com.leenex.exam.knowledge.jobs;

import java.time.Instant;
import java.util.UUID;

/**
 * One background job as stored in the {@code job} table. {@code payload} and {@code result} are JSON text.
 * {@code lastError} is a short, safe message (no stack traces, no provider keys) for the admin screen.
 */
public record Job(
        UUID id,
        String type,
        String idempotencyKey,
        Status status,
        String payload,
        String result,
        int progressDone,
        Integer progressTotal,
        int attempts,
        int maxAttempts,
        Instant runAfter,
        boolean cancelRequested,
        String lastError,
        UUID createdBy,
        Instant createdAt,
        Instant startedAt,
        Instant finishedAt,
        Instant updatedAt) {

    public enum Status {
        QUEUED, RUNNING, SUCCEEDED, FAILED, CANCELLED;

        public boolean finished() {
            return this == SUCCEEDED || this == FAILED || this == CANCELLED;
        }
    }
}
