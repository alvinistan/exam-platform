package com.leenex.exam.knowledge.generation;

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

/** Generation requests and the Temporary AI Bank of questions they produced. */
@Repository
public class GenerationStore {

    /** FIGURES: picture questions made from a book's own figures and captions, without AI (book autopilot). */
    public enum Mode {
        NEW, VARIATION, FIGURES
    }

    public enum Status {
        QUEUED, RUNNING, COMPLETED, FAILED, CANCELLED
    }

    /** A question to make variations of, as the admin gave it. */
    public record Seed(String question, List<String> options, String correct, String explanation) {
    }

    /** A piece of approved material a question was written from. */
    public record Evidence(String id, UUID chunkId, UUID materialId, String title, int pageFrom, int pageTo) {
    }

    public record Request(UUID id, UUID curriculumId, UUID nodeId, String nodeName, Mode mode, Seed seed, int count,
            String difficulty, String subject, String module, String topic, String instructions, Status status,
            UUID modelId, String modelName, String promptVersion, List<Evidence> evidence, int made, int dropped,
            int rejected, List<String> warnings, String error, UUID jobId, UUID createdBy, Instant createdAt,
            Instant finishedAt, int version, CheckRun check, Target target) {
    }

    /** The exam topic a request is for, and why (AI extension Phase 11); null when not given. */
    public record Target(UUID examId, String examTitle, UUID topicId, String topicTitle, String reason) {
    }

    /** The latest answer-checking run of a request (Phase 8), or null fields when never checked. */
    public record CheckRun(Status status, UUID jobId, String modelName, List<String> warnings, String error) {
    }

    /** A problem the checking model reported, by code (see the checking prompt) with its note. */
    public record Issue(String code, String note) {
    }

    /** The newest independent check of a question (Phase 8). */
    public record Check(UUID id, String status, String modelName, String provider, boolean sameProvider,
            String proposedAnswer, String checkerAnswer, boolean agrees, String confidence, Boolean supported, String quote,
            boolean quoteFound, List<Issue> issues, List<String> reasons, Instant createdAt, String promptVersion) {
    }

    public record Question(UUID id, UUID requestId, int position, String question, List<String> options, String correct,
            String explanation, List<String> keyPoints, String difficulty, List<Evidence> evidence, List<String> warnings,
            String status, UUID reviewedBy, Instant reviewedAt, String reviewNote, Instant createdAt, int version,
            String answerSource, UUID answerDecidedBy, Instant answerDecidedAt, String answerNote, Check check,
            UUID sentQuestionId, String sentBank, Instant sentAt, UUID figureId) {

        /**
         * Why this draft can't be sent to the question bank yet, or null when it can (AI extension Phase 9): it must be
         * checked, not failed, and either the checker agreed with its answer or an administrator settled the answer.
         */
        @com.fasterxml.jackson.annotation.JsonProperty("sendBlocker")
        public String sendBlocker() {
            if ("SENT".equals(status)) {
                return "Already in the question bank.";
            }
            if (!"DRAFT".equals(status)) {
                return "Rejected.";
            }
            if (check == null) {
                return "Check the answer with a second model first.";
            }
            if ("FAIL".equals(check.status())) {
                return "It failed the check. Reject it.";
            }
            if ("ADMIN".equals(answerSource)) {
                return null;
            }
            return switch (check.status()) {
                case "NEEDS_REVIEW" -> "The two models disagree. Decide the answer first.";
                case "INSUFFICIENT_EVIDENCE" -> "The pages don't prove the answer. Decide it yourself or reject it.";
                default -> correct.equals(check.proposedAnswer()) ? null : "The answer changed after the check. Check it again.";
            };
        }
    }

    public record NewRequest(UUID curriculumId, UUID nodeId, Mode mode, Seed seed, int count, String difficulty,
            String subject, String module, String topic, String instructions, Target target) {
    }

    public record NewQuestion(String question, List<String> options, String correct, String explanation,
            List<String> keyPoints, String difficulty, List<Evidence> evidence, List<String> warnings, String hash,
            UUID figureId) {

        public NewQuestion(String question, List<String> options, String correct, String explanation,
                List<String> keyPoints, String difficulty, List<Evidence> evidence, List<String> warnings, String hash) {
            this(question, options, correct, explanation, keyPoints, difficulty, evidence, warnings, hash, null);
        }
    }

    private final JdbcClient jdbc;
    private final JsonMapper json;

    public GenerationStore(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    private static Instant time(ResultSet rs, String col) throws SQLException {
        Timestamp t = rs.getTimestamp(col);
        return t == null ? null : t.toInstant();
    }

    private List<String> strings(String array) {
        List<String> out = new ArrayList<>();
        for (JsonNode n : json.readTree(array == null ? "[]" : array)) {
            out.add(n.asString(""));
        }
        return out;
    }

    private List<Evidence> evidence(String array) {
        List<Evidence> out = new ArrayList<>();
        for (JsonNode n : json.readTree(array == null ? "[]" : array)) {
            out.add(new Evidence(n.path("id").asString(""), UUID.fromString(n.path("chunkId").asString()),
                    UUID.fromString(n.path("materialId").asString()), n.path("title").asString(""),
                    n.path("pageFrom").asInt(), n.path("pageTo").asInt()));
        }
        return out;
    }

    private static final String REQUEST = """
            SELECT r.*, n.name AS node_name,
                   (SELECT count(*) FROM generated_question q WHERE q.request_id = r.id AND q.status = 'REJECTED') AS rejected
              FROM generation_request r JOIN knowledge_node n ON n.id = r.node_id
            """;

    private Request mapRequest(ResultSet rs, int i) throws SQLException {
        Seed seed = null;
        String s = rs.getString("seed");
        if (s != null) {
            JsonNode n = json.readTree(s);
            List<String> options = new ArrayList<>();
            n.path("options").forEach(o -> options.add(o.asString("")));
            seed = new Seed(n.path("question").asString(""), options, n.path("correct").asString(""),
                    n.path("explanation").isString() ? n.path("explanation").asString() : null);
        }
        return new Request(rs.getObject("id", UUID.class), rs.getObject("curriculum_id", UUID.class),
                rs.getObject("node_id", UUID.class), rs.getString("node_name"), Mode.valueOf(rs.getString("mode")), seed,
                rs.getInt("count"), rs.getString("difficulty"), rs.getString("subject"), rs.getString("module"),
                rs.getString("topic"), rs.getString("instructions"), Status.valueOf(rs.getString("status")),
                rs.getObject("model_id", UUID.class), rs.getString("model_name"), rs.getString("prompt_version"),
                evidence(rs.getString("evidence")), rs.getInt("made"), rs.getInt("dropped"), rs.getInt("rejected"),
                strings(rs.getString("warnings")), rs.getString("error"), rs.getObject("job_id", UUID.class),
                rs.getObject("created_by", UUID.class), time(rs, "created_at"), time(rs, "finished_at"), rs.getInt("version"),
                new CheckRun(rs.getString("check_status") == null ? null : Status.valueOf(rs.getString("check_status")),
                        rs.getObject("check_job_id", UUID.class), rs.getString("check_model_name"),
                        strings(rs.getString("check_warnings")), rs.getString("check_error")),
                rs.getObject("target_exam_id") == null ? null
                        : new Target(rs.getObject("target_exam_id", UUID.class), rs.getString("target_exam_title"),
                                rs.getObject("target_topic_id", UUID.class), rs.getString("target_topic_title"),
                                rs.getString("target_reason")));
    }

    /** Newest first; only those of one category when {@code categoryId} is given. */
    public List<Request> list(UUID categoryId) {
        return list(categoryId, null);
    }

    /** Newest first, at most 200; optionally one category's, and/or those written for one exam (Phase 11). */
    public List<Request> list(UUID categoryId, UUID targetExamId) {
        return jdbc.sql(REQUEST + """
                         WHERE (CAST(:category AS uuid) IS NULL
                                OR r.curriculum_id IN (SELECT id FROM curriculum WHERE category_id = :category))
                           AND (CAST(:exam AS uuid) IS NULL OR r.target_exam_id = :exam)
                         ORDER BY r.created_at DESC LIMIT 200""")
                .param("category", categoryId).param("exam", targetExamId).query(this::mapRequest).list();
    }

    public Optional<Request> request(UUID id) {
        return jdbc.sql(REQUEST + " WHERE r.id = :id").param("id", id).query(this::mapRequest).optional();
    }

    public UUID create(NewRequest r, UUID by) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO generation_request (id, curriculum_id, node_id, mode, seed, count, difficulty, subject,
                                                        module, topic, instructions, created_by, target_exam_id,
                                                        target_exam_title, target_topic_id, target_topic_title, target_reason)
                        VALUES (:id, :c, :node, :mode, CAST(:seed AS jsonb), :count, :difficulty, :subject, :module, :topic,
                                :instructions, :by, :te, :tet, :tt, :ttt, :tr)""")
                .param("id", id).param("c", r.curriculumId()).param("node", r.nodeId()).param("mode", r.mode().name())
                .param("seed", r.seed() == null ? null : json.writeValueAsString(r.seed())).param("count", r.count())
                .param("difficulty", r.difficulty()).param("subject", r.subject()).param("module", r.module())
                .param("topic", r.topic()).param("instructions", r.instructions()).param("by", by)
                .param("te", r.target() == null ? null : r.target().examId())
                .param("tet", r.target() == null ? null : r.target().examTitle())
                .param("tt", r.target() == null ? null : r.target().topicId())
                .param("ttt", r.target() == null ? null : r.target().topicTitle())
                .param("tr", r.target() == null ? null : r.target().reason()).update();
        return id;
    }

    public void setJob(UUID id, UUID jobId) {
        jdbc.sql("UPDATE generation_request SET job_id = :j WHERE id = :id").param("id", id).param("j", jobId).update();
    }

    public void markRunning(UUID id, UUID modelId, String modelName, String promptVersion, List<Evidence> evidence) {
        jdbc.sql("""
                        UPDATE generation_request SET status = 'RUNNING', model_id = :m, model_name = :name,
                               prompt_version = :p, evidence = CAST(:e AS jsonb), error = NULL
                         WHERE id = :id""")
                .param("id", id).param("m", modelId).param("name", modelName).param("p", promptVersion)
                .param("e", json.writeValueAsString(evidence)).update();
    }

    public void finish(UUID id, Status status, int dropped, List<String> warnings, String error) {
        jdbc.sql("""
                        UPDATE generation_request
                           SET status = :s, dropped = dropped + :d, warnings = CAST(:w AS jsonb), error = :e,
                               made = (SELECT count(*) FROM generated_question WHERE request_id = :id),
                               finished_at = now(), version = version + 1
                         WHERE id = :id""")
                .param("id", id).param("s", status.name()).param("d", dropped).param("w", json.writeValueAsString(warnings))
                .param("e", error == null ? null : error.length() > 1000 ? error.substring(0, 1000) : error).update();
    }

    public void addDropped(UUID id, int dropped) {
        jdbc.sql("UPDATE generation_request SET dropped = dropped + :d WHERE id = :id").param("id", id).param("d", dropped)
                .update();
    }

    public int made(UUID requestId) {
        return jdbc.sql("SELECT count(*) FROM generated_question WHERE request_id = :id").param("id", requestId)
                .query(Integer.class).single();
    }

    /** Keeps the question unless the same one already exists in the curriculum. True when kept. */
    public boolean add(UUID requestId, UUID curriculumId, NewQuestion q) {
        return jdbc.sql("""
                        INSERT INTO generated_question (id, request_id, curriculum_id, position, question, options, correct,
                                                        explanation, key_points, difficulty, evidence, warnings, content_hash,
                                                        figure_id)
                        VALUES (:id, :r, :c, (SELECT coalesce(max(position) + 1, 0) FROM generated_question WHERE request_id = :r),
                                :q, CAST(:options AS jsonb), :correct, :explanation, CAST(:kp AS jsonb), :difficulty,
                                CAST(:evidence AS jsonb), CAST(:warnings AS jsonb), :hash, :figure)
                        ON CONFLICT (curriculum_id, content_hash) DO NOTHING""")
                .param("id", UUID.randomUUID()).param("r", requestId).param("c", curriculumId).param("q", q.question())
                .param("options", json.writeValueAsString(q.options())).param("correct", q.correct())
                .param("explanation", q.explanation()).param("kp", json.writeValueAsString(q.keyPoints()))
                .param("difficulty", q.difficulty()).param("evidence", json.writeValueAsString(q.evidence()))
                .param("warnings", json.writeValueAsString(q.warnings())).param("hash", q.hash())
                .param("figure", q.figureId()).update() == 1;
    }

    /** Question starts already written for this topic, so the model is told not to repeat them. */
    public List<String> existingQuestions(UUID nodeId, int limit) {
        return jdbc.sql("""
                        SELECT q.question FROM generated_question q JOIN generation_request r ON r.id = q.request_id
                         WHERE r.node_id = :n ORDER BY q.created_at DESC LIMIT :limit""")
                .param("n", nodeId).param("limit", limit).query(String.class).list();
    }

    /** A question with its newest check, if any. */
    private static final String QUESTION = """
            SELECT q.*, v.id AS c_id, v.status AS c_status, v.model_name AS c_model, v.provider AS c_provider,
                   v.same_provider AS c_same, v.proposed_answer AS c_proposed, v.checker_answer AS c_answer,
                   v.agrees AS c_agrees, v.confidence AS c_confidence, v.supported AS c_supported, v.quote AS c_quote,
                   v.quote_found AS c_quote_found, v.issues AS c_issues, v.reasons AS c_reasons, v.created_at AS c_at,
                   v.prompt_version AS c_prompt
              FROM generated_question q
              LEFT JOIN LATERAL (SELECT * FROM validation_report r WHERE r.question_id = q.id
                                  ORDER BY r.created_at DESC, r.id LIMIT 1) v ON true
            """;

    List<Issue> issues(String array) {
        List<Issue> out = new ArrayList<>();
        for (JsonNode n : json.readTree(array == null ? "[]" : array)) {
            out.add(new Issue(n.path("code").asString(""), n.path("note").asString("")));
        }
        return out;
    }

    private Question mapQuestion(ResultSet rs, int i) throws SQLException {
        Check check = null;
        if (rs.getObject("c_id") != null) {
            check = new Check(rs.getObject("c_id", UUID.class), rs.getString("c_status"), rs.getString("c_model"),
                    rs.getString("c_provider"), rs.getBoolean("c_same"), rs.getString("c_proposed"), rs.getString("c_answer"),
                    rs.getBoolean("c_agrees"), rs.getString("c_confidence"), rs.getObject("c_supported", Boolean.class),
                    rs.getString("c_quote"), rs.getBoolean("c_quote_found"), issues(rs.getString("c_issues")),
                    strings(rs.getString("c_reasons")), time(rs, "c_at"), rs.getString("c_prompt"));
        }
        return new Question(rs.getObject("id", UUID.class), rs.getObject("request_id", UUID.class), rs.getInt("position"),
                rs.getString("question"), strings(rs.getString("options")), rs.getString("correct"),
                rs.getString("explanation"), strings(rs.getString("key_points")), rs.getString("difficulty"),
                evidence(rs.getString("evidence")), strings(rs.getString("warnings")), rs.getString("status"),
                rs.getObject("reviewed_by", UUID.class), time(rs, "reviewed_at"), rs.getString("review_note"),
                time(rs, "created_at"), rs.getInt("version"), rs.getString("answer_source"),
                rs.getObject("answer_decided_by", UUID.class), time(rs, "answer_decided_at"), rs.getString("answer_note"),
                check, rs.getObject("sent_question_id", UUID.class), rs.getString("sent_bank"), time(rs, "sent_at"),
                rs.getObject("figure_id", UUID.class));
    }

    public List<Question> questions(UUID requestId) {
        return jdbc.sql(QUESTION + " WHERE q.request_id = :r ORDER BY q.position").param("r", requestId)
                .query(this::mapQuestion).list();
    }

    public Optional<Question> question(UUID id) {
        return jdbc.sql(QUESTION + " WHERE q.id = :id").param("id", id).query(this::mapQuestion).optional();
    }

    /** Marks a draft as sent to the question bank. False if it was already sent (or isn't a draft any more). */
    public boolean sent(UUID id, UUID questionId, String bank, UUID by) {
        return jdbc.sql("""
                        UPDATE generated_question SET status = 'SENT', sent_question_id = :q, sent_bank = :bank,
                               sent_by = :by, sent_at = now(), version = version + 1
                         WHERE id = :id AND status = 'DRAFT'""")
                .param("id", id).param("q", questionId).param("bank", bank).param("by", by).update() == 1;
    }

    public boolean review(UUID id, int expectedVersion, String status, String note, UUID by) {
        return jdbc.sql("""
                        UPDATE generated_question SET status = :s, review_note = :note, reviewed_by = :by,
                               reviewed_at = now(), version = version + 1
                         WHERE id = :id AND version = :v AND status <> 'SENT'""")
                .param("id", id).param("v", expectedVersion).param("s", status).param("note", note).param("by", by)
                .update() == 1;
    }

    /** Text of a live evidence piece, for checking a question against what it cites. */
    public record Piece(UUID chunkId, UUID materialId, String title, String sectionTitle, int pageFrom, int pageTo,
            String text) {
    }

    /**
     * Evidence for a topic: pieces of approved, current material linked to the node or to what it contains, in reading
     * order, at most {@code limit} pieces and {@code maxChars} characters.
     */
    public List<Piece> evidenceFor(UUID nodeId, int limit, int maxChars) {
        List<Piece> all = jdbc.sql("""
                        WITH RECURSIVE down(id) AS (
                            SELECT CAST(:n AS uuid)
                            UNION
                            SELECT e.to_id FROM knowledge_edge e JOIN down d ON e.from_id = d.id
                             WHERE e.relation = 'CONTAINS' AND e.status = 'APPROVED')
                        SELECT DISTINCT ON (m.title, c.position) c.id, m.id AS material_id, m.title, s.title AS section_title,
                               c.page_from, c.page_to, c.text
                          FROM node_source ns JOIN down d ON d.id = ns.node_id
                          JOIN chunk c ON c.id = ns.chunk_id
                          JOIN material_version v ON v.id = c.version_id
                          JOIN material m ON m.id = v.material_id AND v.version_no = m.current_version_no
                                           AND m.approval_status = 'APPROVED' AND m.status = 'ACTIVE'
                                           AND m.material_type IN ('TEXTBOOK', 'NOTES', 'SYLLABUS')
                          LEFT JOIN document_section s ON s.id = c.section_id
                         ORDER BY m.title, c.position
                         LIMIT 200""")
                .param("n", nodeId)
                .query((rs, i) -> new Piece(rs.getObject("id", UUID.class), rs.getObject("material_id", UUID.class),
                        rs.getString("title"), rs.getString("section_title"), rs.getInt("page_from"), rs.getInt("page_to"),
                        rs.getString("text")))
                .list();
        List<Piece> out = new ArrayList<>();
        int chars = 0;
        for (Piece p : all) {
            if (out.size() == limit || chars + p.text().length() > maxChars) {
                break;
            }
            out.add(p);
            chars += p.text().length();
        }
        return out;
    }

    public List<String> outcomes(UUID nodeId) {
        return jdbc.sql("SELECT coalesce(code || ' ', '') || text FROM syllabus_outcome WHERE node_id = :n ORDER BY position")
                .param("n", nodeId).query(String.class).list();
    }

    public List<String> facts(UUID nodeId) {
        return jdbc.sql("SELECT statement FROM approved_fact WHERE node_id = :n ORDER BY created_at").param("n", nodeId)
                .query(String.class).list();
    }

    /** A knowledge-map item with its curriculum's subject, level and exam category (may be null). */
    public record NodeInfo(UUID id, UUID curriculumId, String name, String kind, String status, String subject,
            String level, UUID categoryId) {
    }

    public Optional<NodeInfo> node(UUID id) {
        return jdbc.sql("""
                        SELECT n.id, n.curriculum_id, n.name, n.kind, n.status, c.subject, c.level, c.category_id
                          FROM knowledge_node n JOIN curriculum c ON c.id = n.curriculum_id WHERE n.id = :id""")
                .param("id", id)
                .query((rs, i) -> new NodeInfo(rs.getObject("id", UUID.class), rs.getObject("curriculum_id", UUID.class),
                        rs.getString("name"), rs.getString("kind"), rs.getString("status"), rs.getString("subject"),
                        rs.getString("level"), rs.getObject("category_id", UUID.class)))
                .optional();
    }
}
