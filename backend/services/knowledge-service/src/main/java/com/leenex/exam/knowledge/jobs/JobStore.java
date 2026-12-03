package com.leenex.exam.knowledge.jobs;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * The job queue in PostgreSQL. Every state change is one guarded UPDATE, so two workers (or a worker and an
 * administrator) can never both win: a worker can only finish a job it still holds ({@code locked_by}), and
 * claiming uses {@code FOR UPDATE SKIP LOCKED}.
 */
@Repository
public class JobStore {

    static final String CLAIM = """
            UPDATE job j
               SET status = 'RUNNING', attempts = j.attempts + 1, locked_by = :worker,
                   locked_until = now() + make_interval(secs => :leaseSeconds),
                   started_at = coalesce(j.started_at, now()), updated_at = now()
              FROM (SELECT id FROM job
                     WHERE status = 'QUEUED' AND run_after <= now()
                     ORDER BY run_after, id
                     LIMIT :limit
                     FOR UPDATE SKIP LOCKED) c
             WHERE j.id = c.id
            RETURNING j.*""";

    /** A worker that crashed or hung leaves RUNNING rows whose lease has passed; put them back (or end them). */
    static final String RECOVER_EXPIRED = """
            UPDATE job
               SET status = CASE WHEN cancel_requested THEN 'CANCELLED'
                                 WHEN attempts >= max_attempts THEN 'FAILED'
                                 ELSE 'QUEUED' END,
                   finished_at = CASE WHEN cancel_requested OR attempts >= max_attempts THEN now() END,
                   last_error = 'The worker stopped before the job finished.',
                   locked_by = NULL, locked_until = NULL, run_after = now(), updated_at = now()
             WHERE status = 'RUNNING' AND locked_until < now()
            RETURNING id, type, payload, status, last_error""";

    static final String PROGRESS = """
            UPDATE job
               SET progress_done = :done, progress_total = :total,
                   locked_until = now() + make_interval(secs => :leaseSeconds), updated_at = now()
             WHERE id = :id AND status = 'RUNNING' AND locked_by = :worker
            RETURNING cancel_requested""";

    static final String FINISH = """
            UPDATE job
               SET status = :status, result = CAST(:result AS jsonb), last_error = :error, finished_at = now(),
                   locked_by = NULL, locked_until = NULL, updated_at = now()
             WHERE id = :id AND status = 'RUNNING' AND locked_by = :worker""";

    static final String RETRY_LATER = """
            UPDATE job
               SET status = 'QUEUED', last_error = :error, run_after = now() + make_interval(secs => :delaySeconds),
                   locked_by = NULL, locked_until = NULL, updated_at = now()
             WHERE id = :id AND status = 'RUNNING' AND locked_by = :worker""";

    /** A job waiting for other work runs again later; this run doesn't count as an attempt. */
    static final String CONTINUE_LATER = """
            UPDATE job
               SET status = 'QUEUED', attempts = greatest(attempts - 1, 0), last_error = NULL,
                   run_after = now() + make_interval(secs => :delaySeconds),
                   locked_by = NULL, locked_until = NULL, updated_at = now()
             WHERE id = :id AND status = 'RUNNING' AND locked_by = :worker""";

    /** A queued job ends at once; a running one is asked to stop and ends when its handler returns. */
    static final String CANCEL = """
            UPDATE job
               SET status = CASE WHEN status = 'QUEUED' THEN 'CANCELLED' ELSE status END,
                   finished_at = CASE WHEN status = 'QUEUED' THEN now() ELSE finished_at END,
                   cancel_requested = true, updated_at = now()
             WHERE id = :id AND status IN ('QUEUED', 'RUNNING')
            RETURNING *""";

    /** Runs the same row again (same idempotency key), so a retry never creates duplicate work. */
    static final String RETRY_NOW = """
            UPDATE job
               SET status = 'QUEUED', attempts = 0, cancel_requested = false, run_after = now(), result = NULL,
                   last_error = NULL, progress_done = 0, progress_total = NULL, started_at = NULL, finished_at = NULL,
                   updated_at = now()
             WHERE id = :id AND status IN ('FAILED', 'CANCELLED')
            RETURNING *""";

    private static final RowMapper<Job> ROW = JobStore::map;

    private final JdbcClient jdbc;
    private final JobProperties properties;

    public JobStore(JdbcClient jdbc, JobProperties properties) {
        this.jdbc = jdbc;
        this.properties = properties;
    }

    /**
     * Queues a job, or returns the existing job with the same type and idempotency key (whatever its status), so
     * asking twice for the same work never runs it twice.
     */
    @Transactional
    public Job enqueue(String type, String idempotencyKey, String payloadJson, int maxAttempts, UUID createdBy) {
        Optional<Job> created = jdbc.sql("""
                        INSERT INTO job (id, type, idempotency_key, payload, max_attempts, created_by)
                        VALUES (:id, :type, :key, CAST(:payload AS jsonb), :maxAttempts, :createdBy)
                        ON CONFLICT (type, idempotency_key) DO NOTHING
                        RETURNING *""")
                .param("id", UUID.randomUUID())
                .param("type", type)
                .param("key", idempotencyKey)
                .param("payload", payloadJson == null ? "{}" : payloadJson)
                .param("maxAttempts", maxAttempts)
                .param("createdBy", createdBy)
                .query(ROW).optional();
        return created.orElseGet(() -> jdbc.sql("SELECT * FROM job WHERE type = :type AND idempotency_key = :key")
                .param("type", type).param("key", idempotencyKey)
                .query(ROW).single());
    }

    public Optional<Job> find(UUID id) {
        return jdbc.sql("SELECT * FROM job WHERE id = :id").param("id", id).query(ROW).optional();
    }

    /** Newest first, optionally filtered by status and type. */
    public List<Job> list(Job.Status status, String type, int page, int size) {
        return jdbc.sql("""
                        SELECT * FROM job
                         WHERE (CAST(:status AS text) IS NULL OR status = :status)
                           AND (CAST(:type AS text) IS NULL OR type = :type)
                         ORDER BY created_at DESC, id DESC
                         LIMIT :size OFFSET :offset""")
                .param("status", status == null ? null : status.name())
                .param("type", type)
                .param("size", size)
                .param("offset", (long) page * size)
                .query(ROW).list();
    }

    public long count(Job.Status status, String type) {
        return jdbc.sql("""
                        SELECT count(*) FROM job
                         WHERE (CAST(:status AS text) IS NULL OR status = :status)
                           AND (CAST(:type AS text) IS NULL OR type = :type)""")
                .param("status", status == null ? null : status.name())
                .param("type", type)
                .query(Long.class).single();
    }

    /** A job put back in the queue or ended by lease recovery. */
    record Recovered(UUID id, String type, String payload, Job.Status status, String error) {
    }

    List<Recovered> recoverExpiredLeases() {
        return jdbc.sql(RECOVER_EXPIRED)
                .query((rs, n) -> new Recovered(rs.getObject("id", UUID.class), rs.getString("type"),
                        rs.getString("payload"), Job.Status.valueOf(rs.getString("status")), rs.getString("last_error")))
                .list();
    }

    List<Job> claim(String workerId, int limit) {
        if (limit <= 0) {
            return List.of();
        }
        return jdbc.sql(CLAIM)
                .param("worker", workerId)
                .param("leaseSeconds", seconds(properties.lease()))
                .param("limit", limit)
                .query(ROW).list();
    }

    /** Renews the lease and records progress; returns whether a cancel was requested. */
    boolean progress(UUID id, String workerId, int done, Integer total) {
        if (done < 0 || (total != null && total < 0)) {
            throw new IllegalArgumentException("progress must not be negative");
        }
        return jdbc.sql(PROGRESS)
                .param("id", id).param("worker", workerId)
                .param("done", done).param("total", total)
                .param("leaseSeconds", seconds(properties.lease()))
                .query(Boolean.class).optional()
                .orElseThrow(() -> new JobContext.LostLease(id));
    }

    /** Ends a job this worker holds; false when it no longer holds it (the lease ran out and someone else took it). */
    boolean finish(UUID id, String workerId, Job.Status status, String resultJson, String error) {
        if (!status.finished()) {
            throw new IllegalArgumentException("not a final status: " + status);
        }
        return jdbc.sql(FINISH)
                .param("id", id).param("worker", workerId)
                .param("status", status.name()).param("result", resultJson).param("error", error)
                .update() == 1;
    }

    boolean retryLater(UUID id, String workerId, String error, Duration delay) {
        return jdbc.sql(RETRY_LATER)
                .param("id", id).param("worker", workerId).param("error", error)
                .param("delaySeconds", seconds(delay))
                .update() == 1;
    }

    boolean continueLater(UUID id, String workerId, Duration delay) {
        return jdbc.sql(CONTINUE_LATER)
                .param("id", id).param("worker", workerId).param("delaySeconds", seconds(delay))
                .update() == 1;
    }

    /** Empty when the job doesn't exist or has already finished. */
    public Optional<Job> cancel(UUID id) {
        return jdbc.sql(CANCEL).param("id", id).query(ROW).optional();
    }

    /** Empty when the job doesn't exist or isn't FAILED or CANCELLED. */
    public Optional<Job> retry(UUID id) {
        return jdbc.sql(RETRY_NOW).param("id", id).query(ROW).optional();
    }

    private static double seconds(Duration d) {
        return d.toMillis() / 1000.0;
    }

    private static Job map(ResultSet rs, int row) throws SQLException {
        return new Job(
                rs.getObject("id", UUID.class),
                rs.getString("type"),
                rs.getString("idempotency_key"),
                Job.Status.valueOf(rs.getString("status")),
                rs.getString("payload"),
                rs.getString("result"),
                rs.getInt("progress_done"),
                (Integer) rs.getObject("progress_total"),
                rs.getInt("attempts"),
                rs.getInt("max_attempts"),
                instant(rs, "run_after"),
                rs.getBoolean("cancel_requested"),
                rs.getString("last_error"),
                rs.getObject("created_by", UUID.class),
                instant(rs, "created_at"),
                instant(rs, "started_at"),
                instant(rs, "finished_at"),
                instant(rs, "updated_at"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime t = rs.getObject(column, OffsetDateTime.class);
        return t == null ? null : t.toInstant();
    }
}
