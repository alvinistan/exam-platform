package com.leenex.exam.knowledge.validation;

import com.leenex.exam.knowledge.generation.GenerationStore;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Check reports, the request's checking run, and the admin's decision on an answer. */
@Repository
public class CheckStore {

    /** One check, as stored. */
    public record Report(UUID id, UUID questionId, UUID jobId, String modelName, String provider, String writerModel,
            boolean sameProvider, String promptVersion, String status, String proposedAnswer, String checkerAnswer,
            boolean agrees, String confidence, Boolean supported, String quote, boolean quoteFound,
            List<GenerationStore.Issue> issues, List<String> reasons, Instant createdAt) {
    }

    record NewReport(UUID questionId, UUID requestId, UUID jobId, UUID modelId, String modelName, String provider,
            String writerModel, boolean sameProvider, String proposedAnswer, Verdict.Reply reply, Verdict.Result result) {
    }

    /** The live text of a piece a question cites. */
    record CitedPiece(UUID chunkId, String title, int pageFrom, int pageTo, String text) {
    }

    private final JdbcClient jdbc;
    private final JsonMapper json;

    public CheckStore(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public void insert(NewReport r) {
        jdbc.sql("""
                        INSERT INTO validation_report (id, question_id, request_id, job_id, model_id, model_name, provider,
                                                       writer_model, same_provider, prompt_version, status, proposed_answer,
                                                       checker_answer, agrees, confidence, supported, quote, quote_found,
                                                       issues, reasons)
                        VALUES (:id, :q, :r, :job, :model, :name, :provider, :writer, :same, :prompt, :status, :proposed,
                                :answer, :agrees, :confidence, :supported, :quote, :found, CAST(:issues AS jsonb),
                                CAST(:reasons AS jsonb))""")
                .param("id", UUID.randomUUID()).param("q", r.questionId()).param("r", r.requestId()).param("job", r.jobId())
                .param("model", r.modelId()).param("name", r.modelName()).param("provider", r.provider())
                .param("writer", r.writerModel()).param("same", r.sameProvider()).param("prompt", CheckPrompts.VERSION)
                .param("status", r.result().status()).param("proposed", r.proposedAnswer())
                .param("answer", r.reply().answer()).param("agrees", r.result().agrees())
                .param("confidence", r.reply().confidence()).param("supported", r.reply().supported())
                .param("quote", r.reply().quote()).param("found", r.result().quoteFound())
                .param("issues", json.writeValueAsString(r.reply().issues()))
                .param("reasons", json.writeValueAsString(r.result().reasons())).update();
    }

    public boolean checkedBy(UUID questionId, UUID jobId) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM validation_report WHERE question_id = :q AND job_id = :j)")
                .param("q", questionId).param("j", jobId).query(Boolean.class).single();
    }

    public int countByJob(UUID jobId) {
        return jdbc.sql("SELECT count(*) FROM validation_report WHERE job_id = :j").param("j", jobId).query(Integer.class)
                .single();
    }

    /** The checks of one question, newest first. */
    public List<Report> reports(UUID questionId) {
        return jdbc.sql("SELECT * FROM validation_report WHERE question_id = :q ORDER BY created_at DESC, id")
                .param("q", questionId).query(this::map).list();
    }

    private Report map(ResultSet rs, int i) throws SQLException {
        List<GenerationStore.Issue> issues = new ArrayList<>();
        for (JsonNode n : json.readTree(rs.getString("issues"))) {
            issues.add(new GenerationStore.Issue(n.path("code").asString(""), n.path("note").asString("")));
        }
        List<String> reasons = new ArrayList<>();
        json.readTree(rs.getString("reasons")).forEach(n -> reasons.add(n.asString("")));
        Timestamp at = rs.getTimestamp("created_at");
        return new Report(rs.getObject("id", UUID.class), rs.getObject("question_id", UUID.class),
                rs.getObject("job_id", UUID.class), rs.getString("model_name"), rs.getString("provider"),
                rs.getString("writer_model"), rs.getBoolean("same_provider"), rs.getString("prompt_version"),
                rs.getString("status"), rs.getString("proposed_answer"), rs.getString("checker_answer"),
                rs.getBoolean("agrees"), rs.getString("confidence"), rs.getObject("supported", Boolean.class),
                rs.getString("quote"), rs.getBoolean("quote_found"), issues, reasons, at == null ? null : at.toInstant());
    }

    /**
     * The pieces a question cites that are still live: same chunk, its material approved, active and on its current
     * version, and a teaching material type. Pieces replaced by re-indexing are gone.
     */
    List<CitedPiece> cited(List<UUID> chunkIds) {
        if (chunkIds.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                        SELECT c.id, m.title, c.page_from, c.page_to, c.text
                          FROM chunk c
                          JOIN material_version v ON v.id = c.version_id
                          JOIN material m ON m.id = v.material_id AND v.version_no = m.current_version_no
                                           AND m.approval_status = 'APPROVED' AND m.status = 'ACTIVE'
                                           AND m.material_type IN ('TEXTBOOK', 'NOTES', 'SYLLABUS')
                         WHERE c.id IN (:ids)
                         ORDER BY m.title, c.position""")
                .param("ids", chunkIds)
                .query((rs, i) -> new CitedPiece(rs.getObject("id", UUID.class), rs.getString("title"), rs.getInt("page_from"),
                        rs.getInt("page_to"), rs.getString("text")))
                .list();
    }

    /** Marks a checking run as queued; false if one is already queued or running. */
    boolean queue(UUID requestId, UUID jobId, String modelName) {
        return jdbc.sql("""
                        UPDATE generation_request
                           SET check_status = 'QUEUED', check_job_id = :j, check_model_name = :m,
                               check_warnings = '[]'::jsonb, check_error = NULL, version = version + 1
                         WHERE id = :id AND (check_status IS NULL OR check_status NOT IN ('QUEUED', 'RUNNING'))""")
                .param("id", requestId).param("j", jobId).param("m", modelName).update() == 1;
    }

    void running(UUID requestId, UUID jobId) {
        jdbc.sql("UPDATE generation_request SET check_status = 'RUNNING' WHERE id = :id AND check_job_id = :j")
                .param("id", requestId).param("j", jobId).update();
    }

    void finish(UUID requestId, UUID jobId, GenerationStore.Status status, List<String> warnings, String error) {
        jdbc.sql("""
                        UPDATE generation_request
                           SET check_status = :s, check_warnings = CAST(:w AS jsonb), check_error = :e, version = version + 1
                         WHERE id = :id AND check_job_id = :j""")
                .param("id", requestId).param("j", jobId).param("s", status.name())
                .param("w", json.writeValueAsString(warnings))
                .param("e", error == null ? null : error.length() > 1000 ? error.substring(0, 1000) : error).update();
    }

    /** The admin settles the answer. False when someone changed the question since it was read. */
    boolean decide(UUID questionId, int expectedVersion, String correct, String note, UUID by) {
        return jdbc.sql("""
                        UPDATE generated_question
                           SET correct = :c, answer_source = 'ADMIN', answer_decided_by = :by, answer_decided_at = now(),
                               answer_note = :note, version = version + 1
                         WHERE id = :id AND version = :v AND status = 'DRAFT'""")
                .param("id", questionId).param("v", expectedVersion).param("c", correct).param("note", note)
                .param("by", by).update() == 1;
    }

    Optional<UUID> jobOf(UUID requestId) {
        return jdbc.sql("SELECT check_job_id FROM generation_request WHERE id = :id").param("id", requestId)
                .query(UUID.class).optional();
    }
}
