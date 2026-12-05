package com.leenex.exam.knowledge.papers;

import com.leenex.exam.knowledge.ai.AiStore;
import com.leenex.exam.knowledge.ai.AiTask;
import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** Starting extractions, reviewing what they found, and approving questions for import. */
@Service
public class PaperService {

    public record QuestionView(PaperStore.Question question, List<String> problems) {
    }

    public record Detail(PaperStore.Extraction extraction, List<QuestionView> questions) {
    }

    public record Edit(String question, List<String> options, String type, String correct, boolean needsFigure, String topic,
            String difficulty, int seconds, PaperStore.Review status) {
    }

    private final PaperStore store;
    private final PaperExtraction job;
    private final AiStore ai;
    private final TransactionTemplate tx;

    public PaperService(PaperStore store, PaperExtraction job, AiStore ai, TransactionTemplate tx) {
        this.store = store;
        this.job = job;
        this.ai = ai;
        this.tx = tx;
    }

    public Detail detail(UUID id) {
        PaperStore.Extraction e = extraction(id);
        return new Detail(e, store.questions(id).stream().map(q -> new QuestionView(q, ImportRules.problems(q))).toList());
    }

    public Detail start(UUID paperId, UUID markSchemeId, PaperStore.Method method, String subject, String module,
            String sourceLabel, UUID by) {
        PaperStore.VersionText paper = store.currentVersion(paperId)
                .orElseThrow(() -> invalid("paperMaterialId", "Material not found."));
        if (!List.of("PAST_PAPER", "MODEL_PAPER").contains(paper.type())) {
            throw invalid("paperMaterialId", "Choose a past paper or model paper.");
        }
        readable(paper, "paperMaterialId");
        UUID schemeVersion = null;
        if (markSchemeId != null) {
            PaperStore.VersionText scheme = store.currentVersion(markSchemeId)
                    .orElseThrow(() -> invalid("markSchemeMaterialId", "Material not found."));
            if (!"MARK_SCHEME".equals(scheme.type())) {
                throw invalid("markSchemeMaterialId", "Choose a mark scheme.");
            }
            if (!scheme.curriculumId().equals(paper.curriculumId())) {
                throw invalid("markSchemeMaterialId", "The mark scheme is filed under another curriculum.");
            }
            readable(scheme, "markSchemeMaterialId");
            schemeVersion = scheme.versionId();
        }
        if (method == PaperStore.Method.AI && ai.task(AiTask.EXTRACTION).model() == null) {
            throw new ApiException(ProblemCode.CONFLICT,
                    "No model is chosen for reading past papers in AI settings. Choose one, or use the free rules only.");
        }
        UUID finalScheme = schemeVersion;
        UUID id = tx.execute(s -> {
            UUID created = store.create(paper.versionId(), finalScheme, method,
                    blank(subject) == null ? paper.subject() : subject.strip(),
                    blank(module) == null ? "Topics" : module.strip(),
                    blank(sourceLabel) == null ? paper.title() : sourceLabel.strip(), by);
            store.setJob(created, job.enqueue(created, by).id());
            return created;
        });
        return detail(id);
    }

    private static void readable(PaperStore.VersionText v, String field) {
        if (!"ACTIVE".equals(v.status())) {
            throw invalid(field, "This material is archived.");
        }
        if (!"COMPLETED".equals(v.processingStatus())) {
            throw invalid(field, "This file hasn't been read yet. Open it in the material library and wait for reading to finish.");
        }
    }

    @Transactional
    public Detail update(UUID extractionId, UUID questionId, int expectedVersion, Edit in, UUID by) {
        PaperStore.Question before = question(extractionId, questionId);
        PaperStore.Change c = change(in, before.correct(), before.answerSource());
        PaperStore.Question after = preview(before, c);
        if (c.status() == PaperStore.Review.APPROVED && !ImportRules.problems(after).isEmpty()) {
            throw new ApiException(ProblemCode.CONFLICT, "This question can't be approved yet.",
                    Map.of("blockers", ImportRules.problems(after)));
        }
        if (!store.update(questionId, expectedVersion, c, by)) {
            throw new ApiException(ProblemCode.CONFLICT, "Someone else changed this since you opened it. Reload and try again.");
        }
        return detail(extractionId);
    }

    @Transactional
    public Detail add(UUID extractionId, int number, int page, Edit in, UUID by) {
        extraction(extractionId);
        if (store.numberTaken(extractionId, number)) {
            throw invalid("number", "There is already a question " + number + ".");
        }
        PaperStore.Change c = change(in, null, null);
        if (c.status() == PaperStore.Review.APPROVED) {
            PaperStore.Question q = new PaperStore.Question(null, extractionId, number, page, page, c.question(), c.options(),
                    c.type(), c.correct(), c.answerSource(), "ADMIN", c.needsFigure(), c.topic(), null, null, c.difficulty(),
                    c.seconds(), List.of(), c.status(), null, null, 0);
            if (!ImportRules.problems(q).isEmpty()) {
                throw new ApiException(ProblemCode.CONFLICT, "This question can't be approved yet.",
                        Map.of("blockers", ImportRules.problems(q)));
            }
        }
        store.insertManual(extractionId, number, page, c, by);
        return detail(extractionId);
    }

    /** Approves every question still to review that is ready for import. */
    @Transactional
    public int approveReady(UUID extractionId, UUID by) {
        List<UUID> ready = store.questions(extractionId).stream()
                .filter(q -> q.status() == PaperStore.Review.PROPOSED && ImportRules.problems(q).isEmpty())
                .map(PaperStore.Question::id).toList();
        store.approve(ready, by);
        return ready.size();
    }

    public List<List<String>> exportRows(UUID extractionId) {
        PaperStore.Extraction e = extraction(extractionId);
        return store.questions(extractionId).stream()
                .filter(q -> q.status() == PaperStore.Review.APPROVED && ImportRules.problems(q).isEmpty())
                .map(q -> ImportRules.row(e, q)).toList();
    }

    public PaperStore.Extraction extraction(UUID id) {
        return store.extraction(id).orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "Extraction not found."));
    }

    private PaperStore.Question question(UUID extractionId, UUID questionId) {
        return store.question(questionId).filter(q -> q.extractionId().equals(extractionId))
                .orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "Question not found."));
    }

    private static PaperStore.Change change(Edit in, String oldCorrect, String oldSource) {
        String correct;
        try {
            correct = ImportRules.normaliseCorrect(in.correct());
        } catch (IllegalArgumentException e) {
            throw invalid("correct", "Use letters A to E, separated by commas.");
        }
        // an answer the admin types or changes is the admin's, not the mark scheme's
        String source = correct == null ? null : correct.equals(oldCorrect) && oldSource != null ? oldSource : "ADMIN";
        List<String> options = in.options().stream().map(o -> o == null ? "" : o.strip()).toList();
        return new PaperStore.Change(in.question().strip(), options, in.type(), correct, source, in.needsFigure(),
                blank(in.topic()), in.difficulty(), in.seconds(), in.status());
    }

    private static PaperStore.Question preview(PaperStore.Question q, PaperStore.Change c) {
        return new PaperStore.Question(q.id(), q.extractionId(), q.number(), q.pageFrom(), q.pageTo(), c.question(),
                c.options(), c.type(), c.correct(), c.answerSource(), q.foundBy(), c.needsFigure(), c.topic(),
                q.suggestedNodeId(), q.suggestedNodeName(), c.difficulty(), c.seconds(), q.warnings(), c.status(),
                q.reviewedBy(), q.reviewedAt(), q.version());
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    static ApiException invalid(String field, String message) {
        return new ApiException(ProblemCode.VALIDATION_FAILED, "One or more fields are invalid.",
                Map.of("errors", List.of(Map.of("field", field, "message", message))));
    }
}
