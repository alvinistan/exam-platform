package com.leenex.exam.knowledge.generation;

import com.leenex.exam.knowledge.ai.AiGateway;
import com.leenex.exam.knowledge.ai.AiModel;
import com.leenex.exam.knowledge.ai.AiStore;
import com.leenex.exam.knowledge.ai.AiTask;
import com.leenex.exam.knowledge.ai.CostCheck;
import com.leenex.exam.knowledge.categories.CategoryStore;
import com.leenex.exam.knowledge.graph.Names;
import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** Starting generation requests (with a cost preview first), and reviewing what they produced. */
@Service
public class GenerationService {

    public record Input(UUID nodeId, GenerationStore.Mode mode, GenerationStore.Seed seed, int count, String difficulty,
            String subject, String module, String topic, String instructions, GenerationStore.Target target) {
    }

    public record Source(String title, int pageFrom, int pageTo) {
    }

    /**
     * What a request would use and cost, before it is started. Costs are estimates (about four characters per token,
     * and the full output allowance); the usage page shows what was really used.
     */
    public record Preview(String model, boolean free, List<Source> evidence, int calls, int tokensIn, int tokensOut,
            BigDecimal costUsd, BigDecimal monthLeftUsd, BigDecimal dayLeftUsd, BigDecimal jobLimitUsd, String blockedReason) {
    }

    public record Detail(GenerationStore.Request request, List<GenerationStore.Question> questions) {
    }

    private final GenerationStore store;
    private final QuestionGeneration job;
    private final AiStore ai;
    private final CostCheck costs;
    private final CategoryStore categories;
    private final TransactionTemplate tx;

    public GenerationService(GenerationStore store, QuestionGeneration job, AiStore ai, CostCheck costs,
            CategoryStore categories, TransactionTemplate tx) {
        this.store = store;
        this.job = job;
        this.ai = ai;
        this.costs = costs;
        this.categories = categories;
        this.tx = tx;
    }

    public Detail detail(UUID id) {
        GenerationStore.Request r = store.request(id)
                .orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "Request not found."));
        return new Detail(r, store.questions(id));
    }

    public Preview preview(Input in) {
        GenerationStore.NodeInfo node = node(in);
        validate(in);
        QuestionGeneration.Evidence ev = job.evidence(in.nodeId());
        List<Source> sources = ev.pieces().values().stream().map(p -> new Source(p.title(), p.pageFrom(), p.pageTo())).toList();
        AiModel model = ai.choice(AiTask.GENERATION, node.categoryId()).model();
        int calls = (in.count() + QuestionGeneration.PER_CALL - 1) / QuestionGeneration.PER_CALL;
        String sample = Prompts.system(node.subject(), node.level()) + Prompts.request(topic(in, node), store.outcomes(node.id()),
                store.facts(node.id()), in.difficulty(), Math.min(in.count(), QuestionGeneration.PER_CALL), List.of(),
                categories.note(node.categoryId(), false).orElse(null), in.instructions(), in.seed(), ev.blocks());
        int tokensIn = AiGateway.estimateTokens(sample) * calls;
        int tokensOut = QuestionGeneration.OUTPUT_TOKENS_PER_QUESTION * in.count();
        CostCheck.Estimate e = costs.estimate(model, "writing", "No model is chosen for writing questions in AI settings.",
                "questions", tokensIn, tokensOut);
        String blocked = e.modelProblem() != null ? e.modelProblem()
                : ev.blocks().isEmpty() ? "No approved textbook, notes or syllabus is linked to this topic yet."
                : e.budgetProblem();
        BigDecimal cost = e.costUsd();
        BigDecimal monthLeft = e.monthLeftUsd();
        BigDecimal dayLeft = e.dayLeftUsd();
        BigDecimal jobLimit = e.jobLimitUsd();
        return new Preview(model == null ? null : model.displayName(), model != null && model.free(), sources, calls, tokensIn,
                tokensOut, cost, monthLeft, dayLeft, jobLimit, blocked);
    }

    public Detail start(Input in, UUID by) {
        GenerationStore.NodeInfo node = node(in);
        validate(in);
        if (ai.choice(AiTask.GENERATION, node.categoryId()).model() == null) {
            throw new ApiException(ProblemCode.CONFLICT, "No model is chosen for writing questions in AI settings.");
        }
        GenerationStore.Seed seed = in.mode() == GenerationStore.Mode.VARIATION ? in.seed() : null;
        UUID id = tx.execute(t -> {
            UUID created = store.create(new GenerationStore.NewRequest(node.curriculumId(), node.id(), in.mode(), seed,
                    in.count(), in.difficulty(), blank(in.subject()) == null ? node.subject() : in.subject().strip(),
                    blank(in.module()) == null ? "Topics" : in.module().strip(), topic(in, node), blank(in.instructions()), in.target()),
                    by);
            store.setJob(created, job.enqueue(created, by).id());
            return created;
        });
        return detail(id);
    }

    public Detail review(UUID requestId, UUID questionId, int expectedVersion, String status, String note, UUID by) {
        GenerationStore.Question q = store.question(questionId).filter(x -> x.requestId().equals(requestId))
                .orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "Question not found."));
        if ("SENT".equals(q.status())) {
            throw new ApiException(ProblemCode.CONFLICT, "This question is in the question bank now. Review it there.");
        }
        if ("REJECTED".equals(status) && blank(note) == null) {
            throw invalid("note", "Say why, so the writing can be improved.");
        }
        if (!store.review(q.id(), expectedVersion, status, blank(note), by)) {
            throw new ApiException(ProblemCode.CONFLICT, "Someone else changed this since you opened it. Reload and try again.");
        }
        return detail(requestId);
    }

    private GenerationStore.NodeInfo node(Input in) {
        GenerationStore.NodeInfo node = store.node(in.nodeId()).orElseThrow(() -> invalid("nodeId", "Topic not found."));
        if (!"APPROVED".equals(node.status())) {
            throw invalid("nodeId", "Choose an approved chapter, topic or concept from the knowledge map.");
        }
        return node;
    }

    private static void validate(Input in) {
        if (in.mode() == GenerationStore.Mode.FIGURES) {
            throw invalid("mode", "Questions from figures are made by the book autopilot.");
        }
        if (in.mode() == GenerationStore.Mode.VARIATION) {
            GenerationStore.Seed s = in.seed();
            if (s == null || blank(s.question()) == null) {
                throw invalid("seed.question", "Give the question to make variations of.");
            }
            if (s.options() == null || s.options().size() < 2 || s.options().size() > 5
                    || s.options().stream().anyMatch(o -> blank(o) == null)) {
                throw invalid("seed.options", "Give its options (2 to 5).");
            }
            String c = s.correct() == null ? "" : s.correct().strip().toUpperCase(Locale.ROOT);
            if (c.length() != 1 || c.charAt(0) - 'A' < 0 || c.charAt(0) - 'A' >= s.options().size()) {
                throw invalid("seed.correct", "Give the correct letter.");
            }
        }
        if (!List.of("SIMPLE", "MEDIUM", "HARD", "MIXED").contains(in.difficulty())) {
            throw invalid("difficulty", "Choose simple, medium, hard or mixed.");
        }
    }

    private static String topic(Input in, GenerationStore.NodeInfo node) {
        return blank(in.topic()) == null ? Names.withoutNumbering(node.name()) : in.topic().strip();
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    public static ApiException invalid(String field, String message) {
        return new ApiException(ProblemCode.VALIDATION_FAILED, "One or more fields are invalid.",
                Map.of("errors", new ArrayList<>(List.of(Map.of("field", field, "message", message)))));
    }
}
