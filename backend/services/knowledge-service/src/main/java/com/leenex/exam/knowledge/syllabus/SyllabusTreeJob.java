package com.leenex.exam.knowledge.syllabus;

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
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Runs one syllabus run: one AI call through the budget gateway with the texts frozen when the run was made, then
 * {@link SyllabusOutline} checks the reply against the same syllabus pages. A provider error that may pass is retried;
 * a refused or unconfigured call fails at once. A reply that fails the checks is kept to inspect, and can't be applied.
 */
@Component
public class SyllabusTreeJob implements JobHandler {

    public static final String TYPE = "SYLLABUS_TREE";

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final AiGateway ai;
    private final SyllabusText syllabi;

    public SyllabusTreeJob(JdbcClient jdbc, JsonMapper json, AiGateway ai, SyllabusText syllabi) {
        this.jdbc = jdbc;
        this.json = json;
        this.ai = ai;
        this.syllabi = syllabi;
    }

    @Override
    public String type() {
        return TYPE;
    }

    private record Work(UUID categoryId, UUID materialId, Integer from, Integer to, String status, String system,
                        String user, int maxTokens, Double temperature) {
    }

    @Override
    public String run(JobContext context) throws Exception {
        UUID id = UUID.fromString(json.readTree(context.payload()).path("runId").asString());
        Work w = jdbc.sql("""
                        SELECT r.category_id, r.material_id, r.page_from, r.page_to, r.status, r.system_text, r.user_text,
                               r.max_output_tokens, v.temperature
                          FROM syllabus_tree_run r JOIN prompt_version v ON v.id = r.prompt_version_id WHERE r.id = :id""")
                .param("id", id)
                .query((rs, i) -> new Work(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                        (Integer) rs.getObject(3), (Integer) rs.getObject(4), rs.getString(5), rs.getString(6),
                        rs.getString(7), rs.getInt(8), rs.getBigDecimal(9) == null ? null : rs.getBigDecimal(9).doubleValue()))
                .optional().orElseThrow(() -> new PermanentJobFailure("The run no longer exists."));
        if (!"QUEUED".equals(w.status()) && !"RUNNING".equals(w.status())) {
            return null;
        }
        jdbc.sql("UPDATE syllabus_tree_run SET status = 'RUNNING', started_at = coalesce(started_at, now()) WHERE id = :id")
                .param("id", id).update();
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
        String text = syllabi.text(w.categoryId(), w.materialId(), w.from(), w.to()).text();
        SyllabusOutline.Result r = SyllabusOutline.read(json, reply, text);
        finish(id, context.jobId(), r.passed() ? "SUCCEEDED" : "FAILED_VALIDATION", r.output(), r.problems(), null);
        return json.writeValueAsString(Map.of("chapters", r.chapters(), "subtopics", r.subtopics(),
                "outcomes", r.outcomes()));
    }

    @Override
    public void onGaveUp(UUID jobId, String payload, Job.Status status, String error) {
        UUID id = UUID.fromString(json.readTree(payload).path("runId").asString());
        finish(id, jobId, status == Job.Status.CANCELLED ? "CANCELLED" : "FAILED", null, List.of(),
                status == Job.Status.CANCELLED ? "Cancelled." : error);
    }

    private void finish(UUID id, UUID jobId, String status, JsonNode output, List<SyllabusOutline.Check> checks,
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
                UPDATE syllabus_tree_run
                   SET status = :status, output = CAST(:output AS jsonb), validation = CAST(:validation AS jsonb),
                       tokens_in = :in, tokens_out = :out, cost_usd = :cost, provider = :provider, model = :model,
                       error = :error, finished_at = now()
                 WHERE id = :id AND status IN ('QUEUED', 'RUNNING')""")
                .param("id", id).param("status", status)
                .param("output", output == null ? null : json.writeValueAsString(output))
                .param("validation", json.writeValueAsString(checks)).param("in", u.in()).param("out", u.out())
                .param("cost", u.cost().setScale(6, RoundingMode.HALF_UP)).param("provider", u.provider())
                .param("model", u.model())
                .param("error", error == null ? null : error.length() > 2000 ? error.substring(0, 2000) : error)
                .update();
    }
}
