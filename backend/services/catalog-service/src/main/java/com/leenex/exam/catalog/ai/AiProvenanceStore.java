package com.leenex.exam.catalog.ai;

import com.leenex.exam.catalog.question.Bank;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Where each AI-written question came from, and its last review decision (ADR-020). */
@Repository
public class AiProvenanceStore {

    public record Source(String title, int pageFrom, int pageTo) {
    }

    public record Provenance(UUID generatedQuestionId, Bank bank, UUID questionId, UUID requestId, UUID categoryId,
                             String topicName, String curriculum, List<Source> evidence, String writerModel,
                             String writerPrompt, String checkerModel, String checkerPrompt, String checkStatus,
                             List<String> checkReasons, String checkerAnswer, String checkerQuote, boolean quoteFound,
                             String answerSource, String answerNote, UUID sentBy, OffsetDateTime sentAt,
                             UUID reviewedBy, OffsetDateTime reviewedAt, String reviewNote, boolean needsChanges,
                             Image image) {
    }

    /** The labelled picture a question was made from (Phase 12): stored media key and label revision. */
    /** The picture shown: from labels ({@code annotationId}, {@code revision}) or a book figure ({@code figureId}). */
    public record Image(String mediaKey, UUID annotationId, Integer revision, UUID figureId) {
    }

    private final JdbcClient jdbc;
    private final JsonMapper json;

    public AiProvenanceStore(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    Provenance map(ResultSet rs, int i) throws SQLException {
        List<Source> evidence = new ArrayList<>();
        for (JsonNode n : json.readTree(rs.getString("evidence"))) {
            evidence.add(new Source(n.path("title").asString(""), n.path("pageFrom").asInt(), n.path("pageTo").asInt()));
        }
        List<String> reasons = new ArrayList<>();
        json.readTree(rs.getString("check_reasons")).forEach(n -> reasons.add(n.asString("")));
        return new Provenance(rs.getObject("generated_question_id", UUID.class), Bank.valueOf(rs.getString("bank")),
                rs.getObject("question_id", UUID.class), rs.getObject("request_id", UUID.class),
                rs.getObject("category_id", UUID.class), rs.getString("topic_name"), rs.getString("curriculum"), evidence,
                rs.getString("writer_model"), rs.getString("writer_prompt"), rs.getString("checker_model"),
                rs.getString("checker_prompt"), rs.getString("check_status"), reasons, rs.getString("checker_answer"),
                rs.getString("checker_quote"), rs.getBoolean("quote_found"), rs.getString("answer_source"),
                rs.getString("answer_note"), rs.getObject("sent_by", UUID.class),
                rs.getObject("sent_at", OffsetDateTime.class), rs.getObject("reviewed_by", UUID.class),
                rs.getObject("reviewed_at", OffsetDateTime.class), rs.getString("review_note"),
                rs.getBoolean("needs_changes"),
                rs.getString("image_media_key") == null ? null
                        : new Image(rs.getString("image_media_key"), rs.getObject("image_annotation_id", UUID.class),
                                (Integer) rs.getObject("image_revision"), rs.getObject("image_figure_id", UUID.class)));
    }

    public Optional<Provenance> ofQuestion(UUID questionId) {
        return jdbc.sql("SELECT * FROM catalog.ai_provenance WHERE question_id = :q").param("q", questionId)
                .query(this::map).optional();
    }

    Optional<Provenance> ofDraft(UUID generatedQuestionId) {
        return jdbc.sql("SELECT * FROM catalog.ai_provenance WHERE generated_question_id = :g")
                .param("g", generatedQuestionId).query(this::map).optional();
    }

    void insert(Provenance p) {
        jdbc.sql("""
                        INSERT INTO catalog.ai_provenance (generated_question_id, bank, question_id, request_id, category_id,
                               topic_name, curriculum, evidence, writer_model, writer_prompt, checker_model, checker_prompt,
                               check_status, check_reasons, checker_answer, checker_quote, quote_found, answer_source,
                               answer_note, sent_by, image_media_key, image_annotation_id, image_revision,
                               image_figure_id)
                        VALUES (:g, :bank, :q, :r, :c, :topic, :curriculum, CAST(:evidence AS jsonb), :writer, :writerPrompt,
                                :checker, :checkerPrompt, :checkStatus, CAST(:reasons AS jsonb), :checkerAnswer, :quote,
                                :quoteFound, :answerSource, :answerNote, :sentBy, :imageKey, :imageSet, :imageRevision,
                                :imageFigure)""")
                .param("g", p.generatedQuestionId()).param("bank", p.bank().name()).param("q", p.questionId())
                .param("r", p.requestId()).param("c", p.categoryId()).param("topic", p.topicName())
                .param("curriculum", p.curriculum()).param("evidence", json.writeValueAsString(p.evidence()))
                .param("writer", p.writerModel()).param("writerPrompt", p.writerPrompt())
                .param("checker", p.checkerModel()).param("checkerPrompt", p.checkerPrompt())
                .param("checkStatus", p.checkStatus()).param("reasons", json.writeValueAsString(p.checkReasons()))
                .param("checkerAnswer", p.checkerAnswer()).param("quote", p.checkerQuote())
                .param("quoteFound", p.quoteFound()).param("answerSource", p.answerSource())
                .param("answerNote", p.answerNote()).param("sentBy", p.sentBy())
                .param("imageKey", p.image() == null ? null : p.image().mediaKey())
                .param("imageSet", p.image() == null ? null : p.image().annotationId())
                .param("imageRevision", p.image() == null ? null : p.image().revision())
                .param("imageFigure", p.image() == null ? null : p.image().figureId()).update();
    }

    /** A person moved the question to Reviewed. */
    public void approved(UUID questionId, UUID by) {
        jdbc.sql("""
                        UPDATE catalog.ai_provenance SET reviewed_by = :by, reviewed_at = now(), review_note = NULL,
                               needs_changes = false WHERE question_id = :q""")
                .param("q", questionId).param("by", by).update();
    }

    void decided(UUID questionId, UUID by, String note, boolean needsChanges) {
        jdbc.sql("""
                        UPDATE catalog.ai_provenance SET reviewed_by = :by, reviewed_at = now(), review_note = :note,
                               needs_changes = :changes WHERE question_id = :q""")
                .param("q", questionId).param("by", by).param("note", note).param("changes", needsChanges).update();
    }

    /** An administrator changed the question: it can be reviewed again. */
    public void changed(UUID questionId) {
        jdbc.sql("UPDATE catalog.ai_provenance SET needs_changes = false WHERE question_id = :q AND needs_changes")
                .param("q", questionId).update();
    }

    /** The question was copied to the other bank (the original is archived): the record follows the copy. */
    public void moved(UUID oldQuestionId, Bank to, UUID newQuestionId) {
        jdbc.sql("UPDATE catalog.ai_provenance SET bank = :bank, question_id = :n WHERE question_id = :o")
                .param("o", oldQuestionId).param("bank", to.name()).param("n", newQuestionId).update();
    }
}
