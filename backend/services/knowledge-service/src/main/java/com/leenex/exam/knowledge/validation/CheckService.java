package com.leenex.exam.knowledge.validation;

import com.leenex.exam.knowledge.ai.AiGateway;
import com.leenex.exam.knowledge.ai.AiModel;
import com.leenex.exam.knowledge.ai.AiStore;
import com.leenex.exam.knowledge.ai.AiTask;
import com.leenex.exam.knowledge.ai.CostCheck;
import com.leenex.exam.knowledge.categories.CategoryStore;
import com.leenex.exam.knowledge.generation.GenerationService;
import com.leenex.exam.knowledge.generation.GenerationStore;
import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** Checking drafts with a second model (cost check first), and settling answers after a disagreement. */
@Service
public class CheckService {

    /** UNCHECKED: drafts never checked. ALL: every draft. QUESTION: one draft, again. */
    public enum Scope {
        UNCHECKED, ALL, QUESTION
    }

    public record Preview(String model, boolean free, int questions, int tokensIn, int tokensOut, BigDecimal costUsd,
            BigDecimal monthLeftUsd, BigDecimal dayLeftUsd, BigDecimal jobLimitUsd, String blockedReason) {
    }

    private final GenerationStore generation;
    private final GenerationService generationService;
    private final CheckStore checks;
    private final AnswerCheck job;
    private final AiStore ai;
    private final CostCheck costs;
    private final CategoryStore categories;
    private final TransactionTemplate tx;

    public CheckService(GenerationStore generation, GenerationService generationService, CheckStore checks, AnswerCheck job,
            AiStore ai, CostCheck costs, CategoryStore categories, TransactionTemplate tx) {
        this.categories = categories;
        this.generation = generation;
        this.generationService = generationService;
        this.checks = checks;
        this.job = job;
        this.ai = ai;
        this.costs = costs;
        this.tx = tx;
    }

    private GenerationStore.Request request(UUID id) {
        return generation.request(id).orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "Request not found."));
    }

    private List<GenerationStore.Question> chosen(UUID requestId, Scope scope, UUID questionId) {
        List<GenerationStore.Question> drafts = generation.questions(requestId).stream()
                .filter(q -> "DRAFT".equals(q.status())).toList();
        return switch (scope) {
            case UNCHECKED -> drafts.stream().filter(q -> q.check() == null).toList();
            case ALL -> drafts;
            case QUESTION -> {
                if (questionId == null) {
                    throw GenerationService.invalid("questionId", "Choose the question to check.");
                }
                GenerationStore.Question q = generation.question(questionId).filter(x -> x.requestId().equals(requestId))
                        .orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "Question not found."));
                if (!"DRAFT".equals(q.status())) {
                    throw new ApiException(ProblemCode.CONFLICT, "Restore the question before checking it.");
                }
                yield List.of(q);
            }
        };
    }

    /** Why a run can't start now (other than the budget), or null. */
    private String busy(GenerationStore.Request r, List<GenerationStore.Question> questions) {
        if (r.status() == GenerationStore.Status.QUEUED || r.status() == GenerationStore.Status.RUNNING) {
            return "Wait until the writing has finished.";
        }
        if (r.check().status() == GenerationStore.Status.QUEUED || r.check().status() == GenerationStore.Status.RUNNING) {
            return "Answers are already being checked.";
        }
        if (questions.isEmpty()) {
            return "Every draft has been checked already. Choose “Check all again” to check them again.";
        }
        return null;
    }

    public Preview preview(UUID requestId, Scope scope, UUID questionId) {
        GenerationStore.Request r = request(requestId);
        List<GenerationStore.Question> questions = chosen(requestId, scope, questionId);
        GenerationStore.NodeInfo node = generation.node(r.nodeId()).orElseThrow();
        AiStore.Choice choice = ai.choice(AiTask.VALIDATION, node.categoryId());
        AiModel model = choice.model();
        String system = CheckPrompts.system(node.subject(), node.level());
        String note = categories.note(node.categoryId(), true).orElse(null);
        int tokensIn = 0;
        for (GenerationStore.Question q : questions) {
            tokensIn += AiGateway.estimateTokens(system) + AiGateway.estimateTokens(
                    CheckPrompts.request(q.question(), q.options(), job.evidence(q), note));
        }
        int tokensOut = AnswerCheck.OUTPUT_TOKENS * questions.size();
        CostCheck.Estimate e = costs.estimate(model, "checking", "No model is chosen for checking questions in AI settings.",
                "questions", tokensIn, tokensOut);
        String blocked = job.independence(choice, r.modelId());
        if (blocked == null) {
            blocked = e.modelProblem();
        }
        if (blocked == null) {
            blocked = busy(r, questions);
        }
        if (blocked == null) {
            blocked = e.budgetProblem();
        }
        return new Preview(model == null ? null : model.displayName(), model != null && model.free(), questions.size(),
                tokensIn, tokensOut, e.costUsd(), e.monthLeftUsd(), e.dayLeftUsd(), e.jobLimitUsd(), blocked);
    }

    public GenerationService.Detail start(UUID requestId, Scope scope, UUID questionId, UUID by) {
        GenerationStore.Request r = request(requestId);
        List<GenerationStore.Question> questions = chosen(requestId, scope, questionId);
        GenerationStore.NodeInfo node = generation.node(r.nodeId()).orElseThrow();
        AiStore.Choice choice = ai.choice(AiTask.VALIDATION, node.categoryId());
        AiModel model = choice.model();
        String refused = job.independence(choice, r.modelId());
        if (refused == null) {
            refused = busy(r, questions);
        }
        if (refused != null) {
            throw new ApiException(ProblemCode.CONFLICT, refused);
        }
        boolean queued = Boolean.TRUE.equals(tx.execute(t -> {
            UUID jobId = job.enqueue(requestId, questions.stream().map(GenerationStore.Question::id).toList(), by).id();
            if (!checks.queue(requestId, jobId, model.displayName())) {
                t.setRollbackOnly();
                return false;
            }
            return true;
        }));
        if (!queued) {
            throw new ApiException(ProblemCode.CONFLICT, "Answers are already being checked.");
        }
        return generationService.detail(requestId);
    }

    public List<CheckStore.Report> reports(UUID requestId, UUID questionId) {
        generation.question(questionId).filter(x -> x.requestId().equals(requestId))
                .orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "Question not found."));
        return checks.reports(questionId);
    }

    /** The admin settles the answer: the writer's, the checker's, or another option. */
    public GenerationService.Detail decide(UUID requestId, UUID questionId, int expectedVersion, String correct, String note,
            UUID by) {
        GenerationStore.Question q = generation.question(questionId).filter(x -> x.requestId().equals(requestId))
                .orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "Question not found."));
        if (!"DRAFT".equals(q.status())) {
            throw new ApiException(ProblemCode.CONFLICT, "SENT".equals(q.status())
                    ? "This question is in the question bank now. Change it there."
                    : "Restore the question before deciding its answer.");
        }
        String c = correct == null ? "" : correct.strip().toUpperCase(Locale.ROOT);
        if (c.length() != 1 || c.charAt(0) < 'A' || c.charAt(0) - 'A' >= q.options().size()) {
            throw GenerationService.invalid("correct", "Choose one of the options.");
        }
        String n = note == null || note.isBlank() ? null : note.strip();
        if (!checks.decide(questionId, expectedVersion, c, n, by)) {
            throw new ApiException(ProblemCode.CONFLICT, "Someone else changed this since you opened it. Reload and try again.");
        }
        return generationService.detail(requestId);
    }
}
