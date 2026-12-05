package com.leenex.exam.knowledge.monitor;

import com.leenex.exam.knowledge.ai.AiStore;
import com.leenex.exam.knowledge.ai.EmbeddingCache;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * The AI overview for administrators (Phase 13): spending against the budgets, day by day and by task and model, what
 * the embedding cache saved, the health of background jobs, and work waiting for a person. Read-only; days are UTC,
 * like the budgets.
 */
@Service
public class OverviewService {

    /** Share of a budget at which the overview warns. */
    static final int WARN_PCT = 80;
    /** Finished jobs (and failures) are counted over this many days. */
    static final int FAILED_DAYS = 7;

    public record Budget(BigDecimal limitUsd, BigDecimal spentUsd, Integer percent) {
    }

    public record Day(LocalDate day, BigDecimal costUsd, int calls, int failed, int blocked, int cached, BigDecimal savedUsd) {
    }

    public record Group(String key, String label, int calls, int failed, int blocked, int cached, long tokensIn,
                        long tokensOut, BigDecimal costUsd, BigDecimal savedUsd, Integer avgLatencyMs) {
    }

    public record JobType(String type, int queued, int running, int stuck, int succeeded, int failed, int cancelled,
                          Long oldestWaitingSeconds, Integer avgRunSeconds) {
    }

    public record Failure(UUID id, String type, String error, int attempts, Instant finishedAt) {
    }

    public record Waiting(int materialsToApprove, int draftsToCheck, int draftsToDecide, int draftsToSend,
                          int labelsToApprove) {
    }

    /** {@code level}: WARNING or DANGER; {@code area}: BUDGET, CALLS or JOBS. */
    public record Warning(String level, String area, String message) {
    }

    public record Overview(Instant generatedAt, Budget month, Budget today, BigDecimal jobLimitUsd, BigDecimal monthSavedUsd,
                           int monthCachedCalls, long cachedEmbeddings, List<Warning> warnings, List<Day> days,
                           List<Group> byTask, List<Group> byModel, List<JobType> jobs, List<Failure> recentFailures,
                           Waiting waiting) {
    }

    private final JdbcClient jdbc;
    private final AiStore ai;
    private final EmbeddingCache cache;
    private final Clock clock;

    public OverviewService(JdbcClient jdbc, AiStore ai, EmbeddingCache cache, java.util.Optional<Clock> clock) {
        this.jdbc = jdbc;
        this.ai = ai;
        this.cache = cache;
        this.clock = clock.orElse(Clock.systemUTC());
    }

    private static final String SPENT = "status IN ('RESERVED', 'SUCCEEDED', 'UNKNOWN')";

    public Overview overview(int days) {
        Instant now = clock.instant();
        LocalDate today = now.atZone(ZoneOffset.UTC).toLocalDate();
        Instant dayStart = today.atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant monthStart = today.withDayOfMonth(1).atStartOfDay(ZoneOffset.UTC).toInstant();

        BigDecimal monthSpent = sum("cost_usd", SPENT, monthStart);
        BigDecimal todaySpent = sum("cost_usd", SPENT, dayStart);
        Budget month = budget(ai.limit(AiStore.Scope.MONTH), monthSpent);
        Budget day = budget(ai.limit(AiStore.Scope.DAY), todaySpent);
        BigDecimal saved = sum("saved_usd", "status = 'CACHED'", monthStart);
        int cachedCalls = jdbc.sql("SELECT count(*) FROM ai_usage WHERE status = 'CACHED' AND created_at >= :from")
                .param("from", Timestamp.from(monthStart)).query(Integer.class).single();

        List<Day> series = jdbc.sql("""
                        SELECT CAST(d AS date) AS day,
                               coalesce(sum(u.cost_usd) FILTER (WHERE u.status IN ('RESERVED', 'SUCCEEDED', 'UNKNOWN')), 0) AS cost,
                               count(u.id) FILTER (WHERE u.status NOT IN ('BLOCKED', 'CACHED')) AS calls,
                               count(u.id) FILTER (WHERE u.status = 'FAILED') AS failed,
                               count(u.id) FILTER (WHERE u.status = 'BLOCKED') AS blocked,
                               count(u.id) FILTER (WHERE u.status = 'CACHED') AS cached,
                               coalesce(sum(u.saved_usd), 0) AS saved
                          FROM generate_series(CAST(:first AS timestamp), CAST(:last AS timestamp), interval '1 day') d
                          LEFT JOIN ai_usage u ON u.created_at >= (d AT TIME ZONE 'UTC')
                                                AND u.created_at < ((d + interval '1 day') AT TIME ZONE 'UTC')
                         GROUP BY d ORDER BY d""")
                .param("first", today.minusDays(days - 1L).atStartOfDay()).param("last", today.atStartOfDay())
                .query((rs, i) -> new Day(rs.getObject("day", LocalDate.class), rs.getBigDecimal("cost"), rs.getInt("calls"),
                        rs.getInt("failed"), rs.getInt("blocked"), rs.getInt("cached"), rs.getBigDecimal("saved")))
                .list();

        List<Group> byTask = groups("task", "task", monthStart);
        List<Group> byModel = groups("provider || ' · ' || model", "provider || ':' || model", monthStart);

        List<JobType> jobs = jdbc.sql("""
                        SELECT type,
                               count(*) FILTER (WHERE status = 'QUEUED') AS queued,
                               count(*) FILTER (WHERE status = 'RUNNING') AS running,
                               count(*) FILTER (WHERE status = 'RUNNING' AND locked_until < now()) AS stuck,
                               count(*) FILTER (WHERE status = 'SUCCEEDED' AND finished_at >= :since) AS succeeded,
                               count(*) FILTER (WHERE status = 'FAILED' AND finished_at >= :since) AS failed,
                               count(*) FILTER (WHERE status = 'CANCELLED' AND finished_at >= :since) AS cancelled,
                               extract(epoch FROM now() - min(run_after) FILTER (WHERE status = 'QUEUED' AND run_after <= now()))::bigint AS waiting,
                               avg(extract(epoch FROM finished_at - started_at))
                                   FILTER (WHERE status = 'SUCCEEDED' AND finished_at >= :since)::integer AS avg_run
                          FROM job
                         WHERE status IN ('QUEUED', 'RUNNING') OR finished_at >= :since
                         GROUP BY type ORDER BY type""")
                .param("since", Timestamp.from(now.minusSeconds(FAILED_DAYS * 86_400L)))
                .query((rs, i) -> new JobType(rs.getString("type"), rs.getInt("queued"), rs.getInt("running"), rs.getInt("stuck"),
                        rs.getInt("succeeded"), rs.getInt("failed"), rs.getInt("cancelled"),
                        (Long) rs.getObject("waiting"), (Integer) rs.getObject("avg_run")))
                .list();

        List<Failure> failures = jdbc.sql("""
                        SELECT id, type, last_error, attempts, finished_at FROM job
                         WHERE status = 'FAILED' AND finished_at >= :since ORDER BY finished_at DESC LIMIT 10""")
                .param("since", Timestamp.from(now.minusSeconds(FAILED_DAYS * 86_400L)))
                .query((rs, i) -> new Failure(rs.getObject("id", UUID.class), rs.getString("type"), rs.getString("last_error"),
                        rs.getInt("attempts"), rs.getTimestamp("finished_at").toInstant()))
                .list();

        Waiting waiting = jdbc.sql("""
                        WITH latest AS (
                            SELECT q.id, q.answer_source, q.correct, v.status AS check_status, v.proposed_answer
                              FROM generated_question q
                              LEFT JOIN LATERAL (SELECT status, proposed_answer FROM validation_report r
                                                  WHERE r.question_id = q.id ORDER BY created_at DESC, id LIMIT 1) v ON true
                             WHERE q.status = 'DRAFT')
                        SELECT (SELECT count(*) FROM material WHERE status = 'ACTIVE' AND approval_status = 'PENDING') AS materials,
                               (SELECT count(*) FROM latest WHERE check_status IS NULL) AS unchecked,
                               (SELECT count(*) FROM latest WHERE check_status IN ('NEEDS_REVIEW', 'INSUFFICIENT_EVIDENCE')
                                                              AND answer_source <> 'ADMIN') AS to_decide,
                               (SELECT count(*) FROM latest WHERE check_status IS NOT NULL AND check_status <> 'FAIL'
                                   AND (answer_source = 'ADMIN'
                                        OR (check_status IN ('PASS', 'PASS_WITH_WARNINGS') AND correct = proposed_answer))) AS to_send,
                               (SELECT count(*) FROM image_annotation
                                 WHERE latest_revision > coalesce(approved_revision, 0)) AS labels""")
                .query((rs, i) -> new Waiting(rs.getInt("materials"), rs.getInt("unchecked"), rs.getInt("to_decide"),
                        rs.getInt("to_send"), rs.getInt("labels")))
                .single();

        List<Warning> warnings = new ArrayList<>();
        budgetWarning(warnings, "This month's", month);
        budgetWarning(warnings, "Today's", day);
        Day last = series.getLast();
        if (last.blocked() > 0) {
            warnings.add(new Warning("WARNING", "CALLS", last.blocked() + (last.blocked() == 1 ? " AI call was" : " AI calls were")
                    + " blocked by the budgets today."));
        }
        if (last.failed() > 0) {
            warnings.add(new Warning("WARNING", "CALLS", last.failed() + (last.failed() == 1 ? " AI call" : " AI calls")
                    + " failed today. See the newest calls in AI settings."));
        }
        int stuck = jobs.stream().mapToInt(JobType::stuck).sum();
        if (stuck > 0) {
            warnings.add(new Warning("DANGER", "JOBS", stuck + (stuck == 1 ? " job looks" : " jobs look")
                    + " stuck: running, but not heard from. Another worker takes it over by itself; if not, restart knowledge-service."));
        }
        int failed = jobs.stream().mapToInt(JobType::failed).sum();
        if (failed > 0) {
            warnings.add(new Warning("WARNING", "JOBS", failed + (failed == 1 ? " job" : " jobs") + " failed in the last "
                    + FAILED_DAYS + " days."));
        }
        return new Overview(now, month, day, ai.limit(AiStore.Scope.JOB), saved, cachedCalls, cache.size(), warnings, series,
                byTask, byModel, jobs, failures, waiting);
    }

    private BigDecimal sum(String column, String where, Instant from) {
        return jdbc.sql("SELECT coalesce(sum(" + column + "), 0) FROM ai_usage WHERE " + where + " AND created_at >= :from")
                .param("from", Timestamp.from(from)).query(BigDecimal.class).single();
    }

    private List<Group> groups(String label, String key, Instant from) {
        return jdbc.sql("SELECT " + key + " AS k, " + label + " AS label, " + """
                               count(*) FILTER (WHERE status NOT IN ('BLOCKED', 'CACHED')) AS calls,
                               count(*) FILTER (WHERE status = 'FAILED') AS failed,
                               count(*) FILTER (WHERE status = 'BLOCKED') AS blocked,
                               count(*) FILTER (WHERE status = 'CACHED') AS cached,
                               coalesce(sum(tokens_in) FILTER (WHERE status NOT IN ('BLOCKED', 'CACHED')), 0) AS tin,
                               coalesce(sum(tokens_out) FILTER (WHERE status NOT IN ('BLOCKED', 'CACHED')), 0) AS tout,
                               coalesce(sum(cost_usd) FILTER (WHERE status IN ('RESERVED', 'SUCCEEDED', 'UNKNOWN')), 0) AS cost,
                               coalesce(sum(saved_usd), 0) AS saved,
                               avg(latency_ms) FILTER (WHERE status = 'SUCCEEDED')::integer AS latency
                          FROM ai_usage WHERE created_at >= :from
                         GROUP BY 1, 2 ORDER BY cost DESC, calls DESC""")
                .param("from", Timestamp.from(from))
                .query((rs, i) -> new Group(rs.getString("k"), rs.getString("label"), rs.getInt("calls"), rs.getInt("failed"),
                        rs.getInt("blocked"), rs.getInt("cached"), rs.getLong("tin"), rs.getLong("tout"),
                        rs.getBigDecimal("cost"), rs.getBigDecimal("saved"), (Integer) rs.getObject("latency")))
                .list();
    }

    private static Budget budget(BigDecimal limit, BigDecimal spent) {
        Integer pct = limit == null || limit.signum() == 0 ? null
                : spent.multiply(BigDecimal.valueOf(100)).divide(limit, 0, RoundingMode.HALF_UP).intValue();
        return new Budget(limit, spent, pct);
    }

    private static void budgetWarning(List<Warning> warnings, String which, Budget b) {
        if (b.percent() == null) {
            return;
        }
        if (b.percent() >= 100) {
            warnings.add(new Warning("DANGER", "BUDGET", which + " AI budget is used up ($" + b.spentUsd().setScale(2, RoundingMode.HALF_UP)
                    + " of $" + b.limitUsd().toPlainString() + "). Paid calls are blocked until it is raised or renewed."));
        } else if (b.percent() >= WARN_PCT) {
            warnings.add(new Warning("WARNING", "BUDGET", which + " AI budget is " + b.percent() + "% used ($"
                    + b.spentUsd().setScale(2, RoundingMode.HALF_UP) + " of $" + b.limitUsd().toPlainString() + ")."));
        }
    }
}
