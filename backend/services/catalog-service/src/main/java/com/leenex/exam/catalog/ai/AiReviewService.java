package com.leenex.exam.catalog.ai;

import com.leenex.exam.catalog.question.QuestionService;
import com.leenex.exam.catalog.support.AuditLog;
import com.leenex.exam.catalog.support.Requests;
import com.leenex.exam.platform.security.CurrentUser;
import com.leenex.exam.platform.security.PlatformJwt;
import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reviewing AI-written questions (AI extension Phase 9). Reviewers and administrators approve (the question becomes
 * Reviewed), send back for changes, or reject (archived). Only administrators edit and publish, and an AI-written
 * question can only be published once a person has reviewed it.
 */
@Service
public class AiReviewService {

    /** Which AI-written questions to list. */
    public enum State {
        TO_REVIEW, NEEDS_CHANGES, REVIEWED, PUBLISHED, REJECTED, ALL
    }

    public enum Decision {
        APPROVE, SEND_BACK, REJECT
    }

    public record Item(UUID questionId, String bank, String status, boolean needsChanges, String stemText,
                       String difficulty, String topicTitle, String subjectTitle, String topicName, String checkStatus,
                       String answerSource, String writerModel, String checkerModel, UUID categoryId,
                       OffsetDateTime sentAt, OffsetDateTime reviewedAt, String reviewNote) {
    }

    public record Detail(QuestionService.QuestionDetail question, AiProvenanceStore.Provenance provenance) {
    }

    private static final String QUESTIONS = """
            (SELECT 'MAIN' AS bank, q.id, q.status, q.topic_id, v.stem_text, v.difficulty
               FROM bank_main.question q JOIN bank_main.question_version v
                 ON v.question_id = q.id AND v.version_no = q.current_version_no
             UNION ALL
             SELECT 'TRIAL', q.id, q.status, q.topic_id, v.stem_text, v.difficulty
               FROM bank_trial.question q JOIN bank_trial.question_version v
                 ON v.question_id = q.id AND v.version_no = q.current_version_no)""";

    private final JdbcClient jdbc;
    private final AiProvenanceStore provenance;
    private final QuestionService questions;
    private final AuditLog audit;

    public AiReviewService(JdbcClient jdbc, AiProvenanceStore provenance, QuestionService questions, AuditLog audit) {
        this.jdbc = jdbc;
        this.provenance = provenance;
        this.questions = questions;
        this.audit = audit;
    }

    private static String where(State state) {
        return switch (state) {
            case TO_REVIEW -> "q.status = 'DRAFT' AND NOT p.needs_changes";
            case NEEDS_CHANGES -> "q.status = 'DRAFT' AND p.needs_changes";
            case REVIEWED -> "q.status = 'REVIEWED'";
            case PUBLISHED -> "q.status = 'PUBLISHED'";
            case REJECTED -> "q.status = 'ARCHIVED'";
            case ALL -> "true";
        };
    }

    @Transactional(readOnly = true)
    public Requests.Page<Item> list(State state, UUID categoryId, int page, int size) {
        String from = " FROM catalog.ai_provenance p JOIN " + QUESTIONS + " q ON q.bank = p.bank AND q.id = p.question_id"
                + " JOIN catalog.topic t ON t.id = q.topic_id JOIN catalog.module m ON m.id = t.module_id"
                + " JOIN catalog.subject s ON s.id = m.subject_id"
                + " WHERE " + where(state) + " AND (CAST(:c AS uuid) IS NULL OR p.category_id = :c)";
        long total = jdbc.sql("SELECT count(*)" + from).param("c", categoryId).query(Long.class).single();
        // the queue is worked oldest first; finished lists show the newest first
        String order = state == State.TO_REVIEW ? "p.sent_at, p.question_id" : "coalesce(p.reviewed_at, p.sent_at) DESC, p.question_id";
        List<Item> items = jdbc.sql("""
                        SELECT q.id, q.bank, q.status, p.needs_changes, q.stem_text, q.difficulty, t.title AS topic_title,
                               s.title AS subject_title, p.topic_name, p.check_status, p.answer_source, p.writer_model,
                               p.checker_model, p.category_id, p.sent_at, p.reviewed_at, p.review_note""" + from
                        + " ORDER BY " + order + " LIMIT :size OFFSET :offset")
                .param("c", categoryId).param("size", size).param("offset", (long) page * size)
                .query((rs, i) -> new Item(rs.getObject("id", UUID.class), rs.getString("bank"), rs.getString("status"),
                        rs.getBoolean("needs_changes"), rs.getString("stem_text"), rs.getString("difficulty"),
                        rs.getString("topic_title"), rs.getString("subject_title"), rs.getString("topic_name"),
                        rs.getString("check_status"), rs.getString("answer_source"), rs.getString("writer_model"),
                        rs.getString("checker_model"), rs.getObject("category_id", UUID.class),
                        rs.getObject("sent_at", OffsetDateTime.class), rs.getObject("reviewed_at", OffsetDateTime.class),
                        rs.getString("review_note")))
                .list();
        return new Requests.Page<>(items, Requests.PageMeta.of(page, size, total));
    }

    private AiProvenanceStore.Provenance provenance(UUID questionId) {
        return provenance.ofQuestion(questionId)
                .orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "This isn't an AI-written question."));
    }

    @Transactional(readOnly = true)
    public Detail detail(UUID questionId) {
        AiProvenanceStore.Provenance p = provenance(questionId);
        return new Detail(questions.get(questionId), p);
    }

    @Transactional
    public Detail decide(UUID actor, UUID questionId, Decision decision, String note) {
        AiProvenanceStore.Provenance p = provenance(questionId);
        String status = questions.get(questionId).status();
        String n = note == null || note.isBlank() ? null : note.strip();
        if (decision != Decision.APPROVE && n == null) {
            throw Requests.invalid("note", "Say what is wrong, so it can be fixed.");
        }
        switch (decision) {
            case APPROVE -> {
                if (!"DRAFT".equals(status)) {
                    throw new ApiException(ProblemCode.CONFLICT, "Only a question waiting for review can be approved.");
                }
                questions.transition(actor, questionId, "REVIEWED");
            }
            case SEND_BACK -> {
                if (!"DRAFT".equals(status) && !"REVIEWED".equals(status)) {
                    throw new ApiException(ProblemCode.CONFLICT, "Only a question that isn't published can be sent back.");
                }
                if ("REVIEWED".equals(status)) {
                    questions.transition(actor, questionId, "DRAFT");
                }
                provenance.decided(questionId, actor, n, true);
            }
            case REJECT -> {
                if ("ARCHIVED".equals(status)) {
                    throw new ApiException(ProblemCode.CONFLICT, "This question is already rejected.");
                }
                questions.transition(actor, questionId, "ARCHIVED");
                provenance.decided(questionId, actor, n, false);
            }
            default -> throw new IllegalArgumentException(decision.name());
        }
        audit.record(actor, "AI_QUESTION_" + decision.name(), "QUESTION", questionId,
                n == null ? Map.of("bank", p.bank().name()) : Map.of("bank", p.bank().name(), "note", n));
        return detail(questionId);
    }

    /** Administrators only: publish a question a person has reviewed. */
    @Transactional
    public Detail publish(UUID actor, UUID questionId) {
        if (!CurrentUser.hasRole(PlatformJwt.ROLE_ADMIN)) {
            throw new ApiException(ProblemCode.FORBIDDEN, "Only an administrator can publish questions.");
        }
        provenance(questionId);
        questions.transition(actor, questionId, "PUBLISHED");
        return detail(questionId);
    }
}
