package com.leenex.exam.knowledge.lessons;

import com.leenex.exam.knowledge.ai.AiCallException;
import com.leenex.exam.knowledge.ai.AiGateway;
import com.leenex.exam.knowledge.ai.AiProvider;
import com.leenex.exam.knowledge.ai.AiTask;
import com.leenex.exam.knowledge.ai.AiUnavailable;
import com.leenex.exam.knowledge.jobs.Job;
import com.leenex.exam.knowledge.jobs.JobContext;
import com.leenex.exam.knowledge.jobs.JobHandler;
import com.leenex.exam.knowledge.jobs.PermanentJobFailure;
import java.math.BigDecimal;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Runs one lesson generation request: one AI call through the budget gateway with the texts frozen when the request
 * was made, then the output checks ({@link LessonOutput}). A provider error that may pass is retried (up to two more
 * times); a refused or unconfigured call fails at once. Output that fails the checks is kept as FAILED_VALIDATION, to
 * inspect, and can't be inserted into a lesson.
 */
@Component
public class LessonGenerationJob implements JobHandler {

    public static final String TYPE = "LESSON_GENERATION";

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final AiGateway ai;
    private final LessonEvidence evidence;

    public LessonGenerationJob(JdbcClient jdbc, JsonMapper json, AiGateway ai, LessonEvidence evidence) {
        this.jdbc = jdbc;
        this.json = json;
        this.ai = ai;
        this.evidence = evidence;
    }

    @Override
    public String type() {
        return TYPE;
    }

    private record Work(UUID id, UUID categoryId, String status, String outputFormat, String qualification,
                        UUID packageId, List<String> retrieved, List<String> objectives, List<String> allowedBlocks,
                        String system, String user, int maxTokens, int maxChars, Double temperature,
                        UUID promptVersionId) {
    }

    @Override
    public String run(JobContext context) throws Exception {
        UUID id = UUID.fromString(json.readTree(context.payload()).path("requestId").asString());
        Work w = jdbc.sql("SELECT * FROM lesson_generation_request WHERE id = :id").param("id", id)
                .query((rs, i) -> new Work(id, rs.getObject("category_id", UUID.class), rs.getString("status"),
                        rs.getString("output_format"), rs.getString("qualification"),
                        rs.getObject("package_id", UUID.class), LessonGenerationService.strings(rs.getArray("retrieved_ids")),
                        LessonGenerationService.strings(rs.getArray("objective_ids")),
                        LessonGenerationService.strings(rs.getArray("allowed_blocks")), rs.getString("system_text"),
                        rs.getString("user_text"), rs.getInt("max_output_tokens"), rs.getInt("max_output_chars"),
                        rs.getBigDecimal("temperature") == null ? null : rs.getBigDecimal("temperature").doubleValue(),
                        rs.getObject("prompt_version_id", UUID.class)))
                .optional().orElseThrow(() -> new PermanentJobFailure("The request no longer exists."));
        if (!"QUEUED".equals(w.status()) && !"RUNNING".equals(w.status())) {
            return null; // cancelled before it started, or already done
        }
        jdbc.sql("UPDATE lesson_generation_request SET status = 'RUNNING', started_at = coalesce(started_at, now())"
                + " WHERE id = :id").param("id", id).update();

        String reply;
        try {
            reply = ai.complete(AiTask.GENERATION, w.categoryId(),
                    new AiProvider.CompletionRequest(w.system(), w.user(), w.maxTokens(), true, w.temperature()),
                    context.jobId()).text();
        } catch (AiCallException e) {
            if (e.retryable()) {
                throw new IllegalStateException(e.getMessage(), e);
            }
            throw new PermanentJobFailure(e.getMessage());
        } catch (AiUnavailable e) {
            throw new PermanentJobFailure(e.getMessage());
        }
        if (context.cancelRequested()) {
            finish(id, context.jobId(), "CANCELLED", null, List.of(), "Cancelled.");
            return null;
        }

        LessonOutput.Result result;
        if ("JSON".equals(w.outputFormat())) {
            JsonNode schema = jdbc.sql("SELECT output_schema::text FROM prompt_version WHERE id = :v")
                    .param("v", w.promptVersionId()).query(String.class).optional().map(json::readTree).orElse(null);
            result = LessonOutput.jsonOutput(json, reply, schema, w.maxChars());
        } else {
            Map<String, String> levels = evidence.levels(w.packageId());
            result = LessonOutput.lessonBlocks(json, reply, w.allowedBlocks(), Set.copyOf(w.retrieved()),
                    new HashSet<>(w.objectives()), w.qualification(), levels, w.maxChars());
        }
        finish(id, context.jobId(), result.passed() ? "SUCCEEDED" : "FAILED_VALIDATION", result.output(),
                result.problems(), null);
        return json.writeValueAsString(Map.of("status", result.passed() ? "SUCCEEDED" : "FAILED_VALIDATION",
                "chars", result.chars()));
    }

    @Override
    public void onGaveUp(UUID jobId, String payload, Job.Status status, String error) {
        UUID id = UUID.fromString(json.readTree(payload).path("requestId").asString());
        finish(id, jobId, status == Job.Status.CANCELLED ? "CANCELLED" : "FAILED", null, List.of(),
                status == Job.Status.CANCELLED ? "Cancelled." : error);
    }

    /** Ends the request with its usage (what the gateway recorded for the job's AI calls). */
    private void finish(UUID id, UUID jobId, String status, JsonNode output, List<LessonOutput.Check> checks,
                        String error) {
        record Usage(int in, int out, BigDecimal cost, String provider, String model) {
        }
        Usage u = jdbc.sql("""
                        SELECT coalesce(sum(tokens_in), 0), coalesce(sum(tokens_out), 0), coalesce(sum(cost_usd), 0),
                               max(provider), max(model)
                          FROM ai_usage WHERE job_id = :j AND status IN ('SUCCEEDED', 'UNKNOWN')""")
                .param("j", jobId)
                .query((rs, i) -> new Usage(rs.getInt(1), rs.getInt(2), rs.getBigDecimal(3), rs.getString(4),
                        rs.getString(5))).single();
        jdbc.sql("""
                UPDATE lesson_generation_request
                   SET status = :status, output = CAST(:output AS jsonb), validation = CAST(:validation AS jsonb),
                       tokens_in = :in, tokens_out = :out, cost_usd = :cost, provider = :provider, model = :model,
                       error = :error, finished_at = now()
                 WHERE id = :id AND status IN ('QUEUED', 'RUNNING')""")
                .param("id", id).param("status", status)
                .param("output", output == null ? null : json.writeValueAsString(output))
                .param("validation", json.writeValueAsString(checks)).param("in", u.in()).param("out", u.out())
                .param("cost", u.cost().setScale(6, java.math.RoundingMode.HALF_UP)).param("provider", u.provider())
                .param("model", u.model())
                .param("error", error == null ? null : error.length() > 2000 ? error.substring(0, 2000) : error)
                .update();
    }
}
