package com.leenex.exam.knowledge.ai;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The record of every AI call: reserved before it is sent, finished with what it really used. */
@Repository
public class UsageStore {

    public enum Status {
        RESERVED, SUCCEEDED, FAILED, BLOCKED, UNKNOWN,
        /** Answered from the embedding cache (Phase 13): no cost; what it would have cost is in saved_usd. */
        CACHED
    }

    public record Usage(UUID id, Instant createdAt, Instant finishedAt, UUID jobId, AiTask task, UUID modelId,
            String provider, String model, Status status, int tokensIn, int tokensOut, boolean tokensEstimated,
            BigDecimal costUsd, Integer latencyMs, String error) {
    }

    public record Summary(BigDecimal monthUsd, BigDecimal todayUsd, int monthCalls, int monthBlocked, int monthFailed,
            Instant monthStart, Instant dayStart) {
    }

    private final JdbcClient jdbc;

    public UsageStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Start of the current calendar month and day, in UTC. */
    static Instant monthStart(Instant now) {
        LocalDate d = now.atZone(ZoneOffset.UTC).toLocalDate();
        return d.withDayOfMonth(1).atStartOfDay(ZoneOffset.UTC).toInstant();
    }

    static Instant dayStart(Instant now) {
        return now.atZone(ZoneOffset.UTC).toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant();
    }

    /** Serialises budget checks across workers until the transaction ends. */
    void lockBudget() {
        jdbc.sql("SELECT 1 FROM (SELECT pg_advisory_xact_lock(hashtext('ai_budget'))) AS locked").query(Integer.class).single();
    }

    /** What counts as spent: calls that succeeded, are out now, or may have been charged. */
    BigDecimal spentSince(Instant from) {
        return jdbc.sql("""
                        SELECT coalesce(sum(cost_usd), 0) FROM ai_usage
                         WHERE status IN ('RESERVED', 'SUCCEEDED', 'UNKNOWN') AND created_at >= :from""")
                .param("from", Timestamp.from(from)).query(BigDecimal.class).single();
    }

    BigDecimal spentByJob(UUID jobId) {
        return jdbc.sql("""
                        SELECT coalesce(sum(cost_usd), 0) FROM ai_usage
                         WHERE status IN ('RESERVED', 'SUCCEEDED', 'UNKNOWN') AND job_id = :job""")
                .param("job", jobId).query(BigDecimal.class).single();
    }

    UUID insert(UUID jobId, AiTask task, AiModel model, Status status, int tokensIn, int tokensOut, BigDecimal cost,
            String error) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO ai_usage (id, job_id, task, model_id, provider, model, status, tokens_in, tokens_out,
                                              tokens_estimated, cost_usd, error, finished_at)
                        VALUES (:id, :job, :task, :modelId, :provider, :model, :status, :in, :out, true, :cost, :error,
                                CASE WHEN :status = 'RESERVED' THEN NULL ELSE now() END)""")
                .param("id", id).param("job", jobId).param("task", task.name()).param("modelId", model.id())
                .param("provider", model.provider().name()).param("model", model.model()).param("status", status.name())
                .param("in", tokensIn).param("out", tokensOut).param("cost", cost).param("error", trim(error)).update();
        return id;
    }

    /** A cache hit: free, and what the call would have cost. */
    void insertCached(UUID jobId, AiTask task, AiModel model, int tokensIn, BigDecimal saved) {
        jdbc.sql("""
                        INSERT INTO ai_usage (id, job_id, task, model_id, provider, model, status, tokens_in, tokens_out,
                                              tokens_estimated, cost_usd, saved_usd, latency_ms, finished_at)
                        VALUES (:id, :job, :task, :modelId, :provider, :model, 'CACHED', :in, 0, true, 0, :saved, 0, now())""")
                .param("id", UUID.randomUUID()).param("job", jobId).param("task", task.name()).param("modelId", model.id())
                .param("provider", model.provider().name()).param("model", model.model()).param("in", tokensIn)
                .param("saved", saved).update();
    }

    /** Deletes call records older than the given time (they are no longer needed for budgets). */
    public int deleteOlderThan(Instant before) {
        return jdbc.sql("DELETE FROM ai_usage WHERE created_at < :before AND status <> 'RESERVED'")
                .param("before", Timestamp.from(before)).update();
    }

    void finish(UUID id, Status status, int tokensIn, int tokensOut, boolean estimated, BigDecimal cost, long latencyMs,
            String error) {
        jdbc.sql("""
                        UPDATE ai_usage
                           SET status = :status, tokens_in = :in, tokens_out = :out, tokens_estimated = :est,
                               cost_usd = :cost, latency_ms = :latency, error = :error, finished_at = now()
                         WHERE id = :id AND status = 'RESERVED'""")
                .param("id", id).param("status", status.name()).param("in", tokensIn).param("out", tokensOut)
                .param("est", estimated).param("cost", cost).param("latency", (int) Math.min(latencyMs, Integer.MAX_VALUE))
                .param("error", trim(error)).update();
    }

    /** Calls still RESERVED long after they should have finished: the service stopped while they were out. */
    public int markAbandoned(Instant before) {
        return jdbc.sql("""
                        UPDATE ai_usage SET status = 'UNKNOWN', finished_at = now(),
                               error = 'The service stopped while this call was out; the provider may have charged for it.'
                         WHERE status = 'RESERVED' AND created_at < :before""")
                .param("before", Timestamp.from(before)).update();
    }

    public Summary summary(Instant now) {
        Instant month = monthStart(now);
        Instant day = dayStart(now);
        return jdbc.sql("""
                        SELECT coalesce(sum(cost_usd) FILTER (WHERE status IN ('RESERVED', 'SUCCEEDED', 'UNKNOWN')), 0) AS month_usd,
                               coalesce(sum(cost_usd) FILTER (WHERE status IN ('RESERVED', 'SUCCEEDED', 'UNKNOWN')
                                                              AND created_at >= :day), 0) AS today_usd,
                               count(*) FILTER (WHERE status NOT IN ('BLOCKED', 'CACHED')) AS calls,
                               count(*) FILTER (WHERE status = 'BLOCKED') AS blocked,
                               count(*) FILTER (WHERE status = 'FAILED') AS failed
                          FROM ai_usage WHERE created_at >= :month""")
                .param("month", Timestamp.from(month)).param("day", Timestamp.from(day))
                .query((rs, n) -> new Summary(rs.getBigDecimal("month_usd"), rs.getBigDecimal("today_usd"),
                        rs.getInt("calls"), rs.getInt("blocked"), rs.getInt("failed"), month, day))
                .single();
    }

    public List<Usage> recent(int page, int size) {
        return jdbc.sql("SELECT * FROM ai_usage ORDER BY created_at DESC, id LIMIT :size OFFSET :offset")
                .param("size", size).param("offset", page * size)
                .query((rs, n) -> {
                    Timestamp f = rs.getTimestamp("finished_at");
                    return new Usage(rs.getObject("id", UUID.class), rs.getTimestamp("created_at").toInstant(),
                            f == null ? null : f.toInstant(), rs.getObject("job_id", UUID.class),
                            AiTask.valueOf(rs.getString("task")), rs.getObject("model_id", UUID.class),
                            rs.getString("provider"), rs.getString("model"), Status.valueOf(rs.getString("status")),
                            rs.getInt("tokens_in"), rs.getInt("tokens_out"), rs.getBoolean("tokens_estimated"),
                            rs.getBigDecimal("cost_usd"), (Integer) rs.getObject("latency_ms"), rs.getString("error"));
                }).list();
    }

    public long count() {
        return jdbc.sql("SELECT count(*) FROM ai_usage").query(Long.class).single();
    }

    private static String trim(String s) {
        return s == null ? null : s.length() > 1000 ? s.substring(0, 1000) : s;
    }
}
