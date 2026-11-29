package com.leenex.exam.knowledge.generation;

import com.leenex.exam.knowledge.ai.AiCallException;
import com.leenex.exam.knowledge.ai.AiGateway;
import com.leenex.exam.knowledge.ai.AiModel;
import com.leenex.exam.knowledge.ai.AiProvider;
import com.leenex.exam.knowledge.ai.AiStore;
import com.leenex.exam.knowledge.ai.AiTask;
import com.leenex.exam.knowledge.ai.AiUnavailable;
import com.leenex.exam.knowledge.categories.CategoryStore;
import com.leenex.exam.knowledge.jobs.Job;
import com.leenex.exam.knowledge.jobs.JobContext;
import com.leenex.exam.knowledge.jobs.JobHandler;
import com.leenex.exam.knowledge.jobs.JobStore;
import com.leenex.exam.knowledge.jobs.PermanentJobFailure;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Writes questions for a generation request ({@code GENERATION}), a few per AI call, from evidence in approved
 * material only. Each reply goes through {@link Checks}; questions that fail are dropped and more are asked for, up to
 * a limit. Every call goes through the budget gateway. Questions already kept stay kept if the job stops part way.
 */
@Component
public class QuestionGeneration implements JobHandler {

    public static final String TYPE = "GENERATION";
    static final int PER_CALL = 5;
    static final int EVIDENCE_PIECES = 8;
    static final int EVIDENCE_CHARS = 8000;
    static final int OUTPUT_TOKENS_PER_QUESTION = 700;

    private final GenerationStore store;
    private final JobStore jobs;
    private final AiGateway ai;
    private final AiStore aiStore;
    private final CategoryStore categories;
    private final JsonMapper json;

    public QuestionGeneration(GenerationStore store, JobStore jobs, AiGateway ai, AiStore aiStore, CategoryStore categories,
            JsonMapper json) {
        this.store = store;
        this.jobs = jobs;
        this.ai = ai;
        this.aiStore = aiStore;
        this.categories = categories;
        this.json = json;
    }

    record Payload(String requestId) {
    }

    record Result(int made, int dropped) {
    }

    public Job enqueue(UUID requestId, UUID by) {
        return jobs.enqueue(TYPE, "request:" + requestId, json.writeValueAsString(new Payload(requestId.toString())), 3, by);
    }

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public void onGaveUp(UUID jobId, String payload, Job.Status status, String error) {
        UUID id = UUID.fromString(json.readTree(payload).path("requestId").asString());
        store.finish(id, status == Job.Status.CANCELLED ? GenerationStore.Status.CANCELLED : GenerationStore.Status.FAILED,
                0, List.of(), status == Job.Status.CANCELLED ? "Cancelled." : error);
    }

    /** The evidence for a request, numbered E1, E2 … as the model sees it. */
    record Evidence(Map<String, GenerationStore.Piece> pieces, Map<String, GenerationStore.Evidence> refs,
            List<Prompts.Block> blocks) {
    }

    Evidence evidence(UUID nodeId) {
        Map<String, GenerationStore.Piece> pieces = new LinkedHashMap<>();
        Map<String, GenerationStore.Evidence> refs = new LinkedHashMap<>();
        List<Prompts.Block> blocks = new ArrayList<>();
        int n = 1;
        for (GenerationStore.Piece p : store.evidenceFor(nodeId, EVIDENCE_PIECES, EVIDENCE_CHARS)) {
            String id = "E" + n++;
            pieces.put(id, p);
            refs.put(id, new GenerationStore.Evidence(id, p.chunkId(), p.materialId(), p.title(), p.pageFrom(), p.pageTo()));
            String pages = p.pageFrom() == p.pageTo() ? "p. " + p.pageFrom() : "pp. " + p.pageFrom() + "–" + p.pageTo();
            blocks.add(new Prompts.Block(id, p.title() + ", " + pages, p.text()));
        }
        return new Evidence(pieces, refs, blocks);
    }

    @Override
    public String run(JobContext context) throws Exception {
        UUID id = UUID.fromString(json.readTree(context.payload()).path("requestId").asString());
        GenerationStore.Request r = store.request(id)
                .orElseThrow(() -> new PermanentJobFailure("The request no longer exists."));
        GenerationStore.NodeInfo node = store.node(r.nodeId()).orElseThrow();
        AiModel model = aiStore.choice(AiTask.GENERATION, node.categoryId()).model();
        if (model == null) {
            throw new PermanentJobFailure("No model is chosen for writing questions in AI settings.");
        }
        Evidence ev = evidence(r.nodeId());
        if (ev.blocks().isEmpty()) {
            throw new PermanentJobFailure("No approved textbook, notes or syllabus is linked to “" + node.name()
                    + "”. Approve material for this topic first.");
        }
        store.markRunning(id, model.id(), model.displayName(), Prompts.VERSION, new ArrayList<>(ev.refs().values()));

        String system = Prompts.system(node.subject(), node.level());
        List<String> outcomes = store.outcomes(r.nodeId());
        List<String> facts = store.facts(r.nodeId());
        String categoryNote = categories.note(node.categoryId(), false).orElse(null);
        int made = store.made(id);
        int dropped = 0;
        Map<String, Integer> reasons = new TreeMap<>();
        List<String> warnings = new ArrayList<>();
        int calls = 0;
        int maxCalls = (r.count() + PER_CALL - 1) / PER_CALL + 2;
        context.progress(made, r.count());
        while (made < r.count() && calls < maxCalls) {
            if (context.cancelRequested()) {
                store.finish(id, GenerationStore.Status.CANCELLED, dropped, summary(warnings, reasons, made, r.count()), null);
                return json.writeValueAsString(new Result(made, dropped));
            }
            int n = Math.min(PER_CALL, r.count() - made);
            String user = Prompts.request(r.topic(), outcomes, facts, r.difficulty(), n, store.existingQuestions(r.nodeId(), 20),
                    categoryNote, r.instructions(), r.seed(), ev.blocks());
            String reply;
            try {
                reply = ai.complete(AiTask.GENERATION, node.categoryId(),
                        new AiProvider.CompletionRequest(system, user, OUTPUT_TOKENS_PER_QUESTION * n, true, null),
                        context.jobId()).text();
            } catch (AiUnavailable | AiCallException e) {
                if (e instanceof AiCallException c && c.retryable()) {
                    store.addDropped(id, dropped);
                    throw new IllegalStateException(c.getMessage(), c);
                }
                if (made == 0) {
                    throw new PermanentJobFailure(e.getMessage());
                }
                warnings.add("Stopped early: " + e.getMessage());
                break;
            }
            calls++;
            List<JsonNode> got = Checks.parse(json, reply);
            if (got.isEmpty()) {
                reasons.merge("the reply wasn't in the expected form", 1, Integer::sum);
            }
            for (JsonNode q : got) {
                if (made >= r.count()) {
                    break;
                }
                Checks.Outcome o = Checks.check(q, ev.pieces(), ev.refs(), r.difficulty(), r.seed());
                if (o.question() == null) {
                    dropped++;
                    reasons.merge(o.droppedBecause(), 1, Integer::sum);
                } else if (store.add(id, r.curriculumId(), o.question())) {
                    made++;
                } else {
                    dropped++;
                    reasons.merge("the same question already exists", 1, Integer::sum);
                }
            }
            context.progress(made, r.count());
        }
        store.finish(id, GenerationStore.Status.COMPLETED, dropped, summary(warnings, reasons, made, r.count()), null);
        return json.writeValueAsString(new Result(made, dropped));
    }

    private static List<String> summary(List<String> warnings, Map<String, Integer> reasons, int made, int count) {
        List<String> out = new ArrayList<>(warnings);
        if (made < count) {
            out.add(0, "Only " + made + " of " + count + " questions passed the checks.");
        }
        if (!reasons.isEmpty()) {
            List<String> parts = new ArrayList<>();
            reasons.forEach((why, n) -> parts.add(n + " " + why));
            out.add("Dropped by the automatic checks: " + String.join("; ", parts) + ".");
        }
        return out;
    }
}
