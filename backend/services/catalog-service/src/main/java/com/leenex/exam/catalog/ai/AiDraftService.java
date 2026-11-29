package com.leenex.exam.catalog.ai;

import com.leenex.exam.catalog.question.Bank;
import com.leenex.exam.catalog.question.QuestionService;
import com.leenex.exam.catalog.question.RichText;
import com.leenex.exam.catalog.support.AuditLog;
import com.leenex.exam.catalog.support.Requests;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Receives AI-written drafts from knowledge-service (ADR-020). Each becomes an ordinary DRAFT question in the chosen
 * bank, tagged "ai written", with its provenance. Sending the same draft again returns the question already made.
 * Nothing here publishes: a person reviews it, and an administrator publishes it.
 */
@Service
public class AiDraftService {

    public static final String TAG = "ai written";

    public record Draft(UUID generatedQuestionId, UUID requestId, UUID categoryId, Bank bank, UUID topicId, UUID sentBy,
                        String question, List<String> options, String correct, String explanation, List<String> keyPoints,
                        String difficulty, Integer estSeconds, String topicName, String curriculum,
                        List<AiProvenanceStore.Source> evidence, String writerModel, String writerPrompt,
                        String checkerModel, String checkerPrompt, String checkStatus, List<String> checkReasons,
                        String checkerAnswer, String checkerQuote, boolean quoteFound, String answerSource,
                        String answerNote) {
    }

    public record Received(UUID questionId, Bank bank, String status, boolean created) {
    }

    private final QuestionService questions;
    private final AiProvenanceStore provenance;
    private final RichText richText;
    private final AuditLog audit;

    public AiDraftService(QuestionService questions, AiProvenanceStore provenance, RichText richText, AuditLog audit) {
        this.questions = questions;
        this.provenance = provenance;
        this.richText = richText;
        this.audit = audit;
    }

    @Transactional
    public Received receive(Draft d) {
        var existing = provenance.ofDraft(d.generatedQuestionId());
        if (existing.isPresent()) {
            var p = existing.get();
            return new Received(p.questionId(), p.bank(), questions.get(p.questionId()).status(), false);
        }
        if (!"ADMIN".equals(d.answerSource())
                && !("PASS".equals(d.checkStatus()) || "PASS_WITH_WARNINGS".equals(d.checkStatus()))) {
            throw Requests.invalid("checkStatus", "only drafts whose answer the check confirmed, or an administrator settled, are accepted");
        }
        int correct = d.correct() == null || d.correct().length() != 1 ? -1 : d.correct().charAt(0) - 'A';
        if (correct < 0 || correct >= d.options().size()) {
            throw Requests.invalid("correct", "must be the letter of one of the options");
        }
        List<QuestionService.OptionInput> options = new ArrayList<>();
        for (int i = 0; i < d.options().size(); i++) {
            options.add(new QuestionService.OptionInput(richText.fromPlainText(d.options().get(i)), null, null, i == correct,
                    null));
        }
        int seconds = d.estSeconds() != null ? d.estSeconds() : switch (d.difficulty()) {
            case "SIMPLE" -> 45;
            case "HARD" -> 120;
            default -> 75;
        };
        List<String> keyPoints = d.keyPoints() == null ? List.of()
                : d.keyPoints().stream().map(String::strip).filter(k -> !k.isEmpty())
                        .map(k -> k.length() > 300 ? k.substring(0, 300) : k).limit(10).toList();
        QuestionService.QuestionDetail q = questions.create(d.sentBy(), d.bank(), new QuestionService.Input(d.topicId(),
                "SINGLE", richText.fromPlainText(d.question()), null, null, options,
                richText.fromPlainText(d.explanation()), List.of(), keyPoints, d.difficulty(), seconds, BigDecimal.ONE,
                List.of(TAG)));
        provenance.insert(new AiProvenanceStore.Provenance(d.generatedQuestionId(), d.bank(), q.id(), d.requestId(),
                d.categoryId(), d.topicName(), d.curriculum(), d.evidence(), d.writerModel(), d.writerPrompt(),
                d.checkerModel(), d.checkerPrompt(), d.checkStatus(),
                d.checkReasons() == null ? List.of() : d.checkReasons(), d.checkerAnswer(), d.checkerQuote(),
                d.quoteFound(), d.answerSource(), d.answerNote(), d.sentBy(), null, null, null, null, false));
        audit.record(d.sentBy(), "AI_DRAFT_RECEIVED", "QUESTION", q.id(),
                Map.of("bank", d.bank().name(), "generatedQuestionId", d.generatedQuestionId().toString()));
        return new Received(q.id(), d.bank(), q.status(), true);
    }
}
