package com.leenex.exam.knowledge.papers;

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

/** Extractions and the questions found in them. */
@Repository
public class PaperStore {

    public enum Method {
        RULES, AI
    }

    public enum Status {
        QUEUED, RUNNING, COMPLETED, FAILED
    }

    public enum Review {
        PROPOSED, APPROVED, REJECTED
    }

    public record Counts(int total, int approved, int rejected, int withAnswer, int needsFigure) {
    }

    public record Extraction(UUID id, UUID paperVersionId, UUID paperMaterialId, String paperTitle, int paperVersionNo,
            UUID markSchemeVersionId, UUID markSchemeMaterialId, String markSchemeTitle, UUID curriculumId,
            Method method, Status status, String error, String subject, String module, String sourceLabel, UUID jobId,
            List<String> warnings, Counts counts, UUID createdBy, Instant createdAt, Instant finishedAt, int version) {
    }

    public record Question(UUID id, UUID extractionId, int number, int pageFrom, int pageTo, String question,
            List<String> options, String type, String correct, String answerSource, String foundBy, boolean needsFigure,
            String topic, UUID suggestedNodeId, String suggestedNodeName, String difficulty, int seconds,
            List<String> warnings, Review status, UUID reviewedBy, Instant reviewedAt, int version) {
    }

    /** A question as the job writes it. */
    public record NewQuestion(int number, int pageFrom, int pageTo, String question, List<String> options, String correct,
            String answerSource, String foundBy, boolean needsFigure, String topic, UUID suggestedNodeId,
            List<String> warnings) {
    }

    public record Change(String question, List<String> options, String type, String correct, String answerSource,
            boolean needsFigure, String topic, String difficulty, int seconds, Review status) {
    }

    private final JdbcClient jdbc;
    private final JsonMapper json;

    public PaperStore(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    private static Instant time(ResultSet rs, String col) throws SQLException {
        Timestamp t = rs.getTimestamp(col);
        return t == null ? null : t.toInstant();
    }

    private List<String> strings(String jsonArray) {
        List<String> out = new ArrayList<>();
        for (JsonNode n : json.readTree(jsonArray == null ? "[]" : jsonArray)) {
            out.add(n.asString(""));
        }
        return out;
    }

    private static final String EXTRACTION = """
            SELECT e.*, pv.material_id AS paper_material_id, pm.title AS paper_title, pv.version_no AS paper_version_no,
                   pm.curriculum_id, mv.material_id AS scheme_material_id, mm.title AS scheme_title,
                   (SELECT count(*) FROM extracted_question q WHERE q.extraction_id = e.id) AS total,
                   (SELECT count(*) FROM extracted_question q WHERE q.extraction_id = e.id AND q.status = 'APPROVED') AS approved,
                   (SELECT count(*) FROM extracted_question q WHERE q.extraction_id = e.id AND q.status = 'REJECTED') AS rejected,
                   (SELECT count(*) FROM extracted_question q WHERE q.extraction_id = e.id AND q.correct IS NOT NULL) AS with_answer,
                   (SELECT count(*) FROM extracted_question q WHERE q.extraction_id = e.id AND q.needs_figure) AS figures
              FROM paper_extraction e
              JOIN material_version pv ON pv.id = e.paper_version_id
              JOIN material pm ON pm.id = pv.material_id
              LEFT JOIN material_version mv ON mv.id = e.mark_scheme_version_id
              LEFT JOIN material mm ON mm.id = mv.material_id
            """;

    private Extraction mapExtraction(ResultSet rs, int i) throws SQLException {
        return new Extraction(rs.getObject("id", UUID.class), rs.getObject("paper_version_id", UUID.class),
                rs.getObject("paper_material_id", UUID.class), rs.getString("paper_title"), rs.getInt("paper_version_no"),
                rs.getObject("mark_scheme_version_id", UUID.class), rs.getObject("scheme_material_id", UUID.class),
                rs.getString("scheme_title"), rs.getObject("curriculum_id", UUID.class),
                Method.valueOf(rs.getString("method")), Status.valueOf(rs.getString("status")), rs.getString("error"),
                rs.getString("subject"), rs.getString("module"), rs.getString("source_label"),
                rs.getObject("job_id", UUID.class), strings(rs.getString("warnings")),
                new Counts(rs.getInt("total"), rs.getInt("approved"), rs.getInt("rejected"), rs.getInt("with_answer"),
                        rs.getInt("figures")),
                rs.getObject("created_by", UUID.class), time(rs, "created_at"), time(rs, "finished_at"), rs.getInt("version"));
    }

    /** Newest first; only those of one category when {@code categoryId} is given. */
    public List<Extraction> list(UUID categoryId) {
        return jdbc.sql(EXTRACTION + """
                         WHERE CAST(:category AS uuid) IS NULL
                            OR pm.curriculum_id IN (SELECT id FROM curriculum WHERE category_id = :category)
                         ORDER BY e.created_at DESC LIMIT 200""")
                .param("category", categoryId).query(this::mapExtraction).list();
    }

    public Optional<Extraction> extraction(UUID id) {
        return jdbc.sql(EXTRACTION + " WHERE e.id = :id").param("id", id).query(this::mapExtraction).optional();
    }

    public UUID create(UUID paperVersionId, UUID markSchemeVersionId, Method method, String subject, String module,
            String sourceLabel, UUID by) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO paper_extraction (id, paper_version_id, mark_scheme_version_id, method, subject, module,
                                                      source_label, created_by)
                        VALUES (:id, :paper, :scheme, :method, :subject, :module, :label, :by)""")
                .param("id", id).param("paper", paperVersionId).param("scheme", markSchemeVersionId)
                .param("method", method.name()).param("subject", subject).param("module", module)
                .param("label", sourceLabel).param("by", by).update();
        return id;
    }

    public void setJob(UUID id, UUID jobId) {
        jdbc.sql("UPDATE paper_extraction SET job_id = :job WHERE id = :id").param("id", id).param("job", jobId).update();
    }

    public void markRunning(UUID id) {
        jdbc.sql("UPDATE paper_extraction SET status = 'RUNNING', error = NULL WHERE id = :id").param("id", id).update();
    }

    public void markFailed(UUID id, String error) {
        jdbc.sql("UPDATE paper_extraction SET status = 'FAILED', error = :e, finished_at = now() WHERE id = :id")
                .param("id", id).param("e", error == null ? null : error.length() > 1000 ? error.substring(0, 1000) : error)
                .update();
    }

    /** Replaces the extraction's questions with what the job found, and marks it COMPLETED. */
    public void complete(UUID id, List<NewQuestion> questions, List<String> warnings) {
        jdbc.sql("DELETE FROM extracted_question WHERE extraction_id = :id").param("id", id).update();
        for (NewQuestion q : questions) {
            jdbc.sql("""
                            INSERT INTO extracted_question (id, extraction_id, number, page_from, page_to, question, options,
                                                            correct, answer_source, found_by, needs_figure, topic,
                                                            suggested_node_id, warnings)
                            VALUES (:id, :e, :n, :from, :to, :q, CAST(:options AS jsonb), :correct, :source, :found,
                                    :figure, :topic, :node, CAST(:warnings AS jsonb))""")
                    .param("id", UUID.randomUUID()).param("e", id).param("n", q.number()).param("from", q.pageFrom())
                    .param("to", q.pageTo()).param("q", cap(q.question(), 5000))
                    .param("options", json.writeValueAsString(q.options().stream().map(o -> cap(o, 2000)).toList()))
                    .param("correct", q.correct()).param("source", q.answerSource()).param("found", q.foundBy())
                    .param("figure", q.needsFigure()).param("topic", q.topic()).param("node", q.suggestedNodeId())
                    .param("warnings", json.writeValueAsString(q.warnings())).update();
        }
        jdbc.sql("""
                        UPDATE paper_extraction SET status = 'COMPLETED', warnings = CAST(:w AS jsonb), finished_at = now(),
                               version = version + 1
                         WHERE id = :id""")
                .param("id", id).param("w", json.writeValueAsString(warnings)).update();
    }

    private static String cap(String s, int max) {
        return s == null ? "" : s.length() > max ? s.substring(0, max) : s;
    }

    private Question mapQuestion(ResultSet rs, int i) throws SQLException {
        return new Question(rs.getObject("id", UUID.class), rs.getObject("extraction_id", UUID.class), rs.getInt("number"),
                rs.getInt("page_from"), rs.getInt("page_to"), rs.getString("question"), strings(rs.getString("options")),
                rs.getString("type"), rs.getString("correct"), rs.getString("answer_source"), rs.getString("found_by"),
                rs.getBoolean("needs_figure"), rs.getString("topic"), rs.getObject("suggested_node_id", UUID.class),
                rs.getString("node_name"), rs.getString("difficulty"), rs.getInt("seconds"), strings(rs.getString("warnings")),
                Review.valueOf(rs.getString("status")), rs.getObject("reviewed_by", UUID.class), time(rs, "reviewed_at"),
                rs.getInt("version"));
    }

    private static final String QUESTION = """
            SELECT q.*, n.name AS node_name FROM extracted_question q
              LEFT JOIN knowledge_node n ON n.id = q.suggested_node_id
            """;

    public List<Question> questions(UUID extractionId) {
        return jdbc.sql(QUESTION + " WHERE q.extraction_id = :e ORDER BY q.number").param("e", extractionId)
                .query(this::mapQuestion).list();
    }

    public Optional<Question> question(UUID id) {
        return jdbc.sql(QUESTION + " WHERE q.id = :id").param("id", id).query(this::mapQuestion).optional();
    }

    public boolean numberTaken(UUID extractionId, int number) {
        return jdbc.sql("SELECT count(*) FROM extracted_question WHERE extraction_id = :e AND number = :n")
                .param("e", extractionId).param("n", number).query(Integer.class).single() > 0;
    }

    public boolean update(UUID id, int expectedVersion, Change c, UUID by) {
        return jdbc.sql("""
                        UPDATE extracted_question
                           SET question = :q, options = CAST(:options AS jsonb), type = :type, correct = :correct,
                               answer_source = :source, needs_figure = :figure, topic = :topic, difficulty = :difficulty,
                               seconds = :seconds,
                               reviewed_by = CASE WHEN status <> :status THEN :by ELSE reviewed_by END,
                               reviewed_at = CASE WHEN status <> :status THEN now() ELSE reviewed_at END,
                               status = :status, version = version + 1
                         WHERE id = :id AND version = :expected""")
                .param("id", id).param("expected", expectedVersion).param("q", c.question())
                .param("options", json.writeValueAsString(c.options())).param("type", c.type())
                .param("correct", c.correct()).param("source", c.answerSource()).param("figure", c.needsFigure())
                .param("topic", c.topic()).param("difficulty", c.difficulty()).param("seconds", c.seconds())
                .param("status", c.status().name()).param("by", by).update() == 1;
    }

    public UUID insertManual(UUID extractionId, int number, int page, Change c, UUID by) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO extracted_question (id, extraction_id, number, page_from, page_to, question, options,
                                                        type, correct, answer_source, found_by, needs_figure, topic,
                                                        difficulty, seconds, status, reviewed_by, reviewed_at)
                        VALUES (:id, :e, :n, :page, :page, :q, CAST(:options AS jsonb), :type, :correct, :source, 'ADMIN',
                                :figure, :topic, :difficulty, :seconds, :status, :by,
                                CASE WHEN :status = 'PROPOSED' THEN NULL ELSE now() END)""")
                .param("id", id).param("e", extractionId).param("n", number).param("page", page)
                .param("q", c.question()).param("options", json.writeValueAsString(c.options())).param("type", c.type())
                .param("correct", c.correct()).param("source", c.answerSource()).param("figure", c.needsFigure())
                .param("topic", c.topic()).param("difficulty", c.difficulty()).param("seconds", c.seconds())
                .param("status", c.status().name()).param("by", by).update();
        return id;
    }

    public void approve(List<UUID> ids, UUID by) {
        for (UUID id : ids) {
            jdbc.sql("""
                            UPDATE extracted_question SET status = 'APPROVED', reviewed_by = :by, reviewed_at = now(),
                                   version = version + 1
                             WHERE id = :id AND status = 'PROPOSED'""")
                    .param("id", id).param("by", by).update();
        }
    }

    // ---- what the job reads ----

    public record VersionText(UUID versionId, UUID materialId, String title, String type, UUID curriculumId,
            String subject, String processingStatus, String status) {
    }

    public Optional<VersionText> currentVersion(UUID materialId) {
        return jdbc.sql("""
                        SELECT v.id, m.id AS material_id, m.title, m.material_type, m.curriculum_id, c.subject,
                               v.processing_status, m.status
                          FROM material m JOIN material_version v ON v.material_id = m.id AND v.version_no = m.current_version_no
                          JOIN curriculum c ON c.id = m.curriculum_id
                         WHERE m.id = :id""")
                .param("id", materialId)
                .query((rs, i) -> new VersionText(rs.getObject("id", UUID.class), rs.getObject("material_id", UUID.class),
                        rs.getString("title"), rs.getString("material_type"), rs.getObject("curriculum_id", UUID.class),
                        rs.getString("subject"), rs.getString("processing_status"), rs.getString("status")))
                .optional();
    }

    public List<PaperParser.Page> pages(UUID versionId) {
        return jdbc.sql("SELECT page_no, text FROM document_page WHERE version_id = :v ORDER BY page_no").param("v", versionId)
                .query((rs, i) -> new PaperParser.Page(rs.getInt("page_no"), rs.getString("text"))).list();
    }

    public record Suggestion(UUID nodeId, String name) {
    }

    /**
     * The approved chapter or topic whose teaching material best matches the words of a question, from textbooks,
     * notes and syllabuses of the curriculum (never from past papers or mark schemes). Keyword search only: no AI cost.
     */
    public Optional<Suggestion> suggestTopic(UUID curriculumId, String text) {
        List<String> words = new ArrayList<>();
        for (String w : text.toLowerCase(java.util.Locale.ROOT).split("[^a-z0-9]+")) {
            if (w.length() >= 4 && !words.contains(w) && words.size() < 30) {
                words.add(w);
            }
        }
        if (words.isEmpty()) {
            return Optional.empty();
        }
        return jdbc.sql("""
                        WITH q AS (SELECT to_tsquery('english', :words) AS query),
                        best AS (
                            SELECT c.id, ts_rank_cd(c.tsv, q.query) AS rank
                              FROM chunk c CROSS JOIN q
                              JOIN material_version v ON v.id = c.version_id
                              JOIN material m ON m.id = v.material_id AND v.version_no = m.current_version_no
                             WHERE m.curriculum_id = :c AND m.approval_status = 'APPROVED' AND m.status = 'ACTIVE'
                               AND m.material_type IN ('TEXTBOOK', 'NOTES', 'SYLLABUS')
                               AND c.tsv @@ q.query
                             ORDER BY rank DESC, c.id LIMIT 5)
                        SELECT n.id, n.name FROM best b
                          JOIN node_source ns ON ns.chunk_id = b.id
                          JOIN knowledge_node n ON n.id = ns.node_id AND n.kind <> 'CONCEPT' AND n.status = 'APPROVED'
                         GROUP BY n.id, n.name, n.kind
                         ORDER BY sum(b.rank) DESC, CASE n.kind WHEN 'TOPIC' THEN 0 WHEN 'SUBTOPIC' THEN 1 ELSE 2 END
                         LIMIT 1""")
                .param("words", String.join(" | ", words)).param("c", curriculumId)
                .query((rs, i) -> new Suggestion(rs.getObject("id", UUID.class), rs.getString("name"))).optional();
    }
}
