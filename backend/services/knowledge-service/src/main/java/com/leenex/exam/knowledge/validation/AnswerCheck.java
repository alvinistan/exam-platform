package com.leenex.exam.knowledge.validation;

import com.leenex.exam.knowledge.ai.AiCallException;
import com.leenex.exam.knowledge.ai.AiGateway;
import com.leenex.exam.knowledge.ai.AiModel;
import com.leenex.exam.knowledge.ai.AiProvider;
import com.leenex.exam.knowledge.ai.AiStore;
import com.leenex.exam.knowledge.ai.AiTask;
import com.leenex.exam.knowledge.ai.AiUnavailable;
import com.leenex.exam.knowledge.categories.CategoryStore;
import com.leenex.exam.knowledge.generation.GenerationStore;
import com.leenex.exam.knowledge.jobs.Job;
import com.leenex.exam.knowledge.jobs.JobContext;
import com.leenex.exam.knowledge.jobs.JobHandler;
import com.leenex.exam.knowledge.jobs.JobStore;
import com.leenex.exam.knowledge.jobs.PermanentJobFailure;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Checks drafts of a generation request ({@code ANSWER_CHECK}) with the VALIDATION model, one question per call. The
 * checker sees only the question, its options and the live pages it cites. A question already checked by this job is
 * skipped, so a retried job doesn't pay twice.
 */
@Component
public class AnswerCheck implements JobHandler {

    public static final String TYPE = "ANSWER_CHECK";
    static final int OUTPUT_TOKENS = 500;

    private final CheckStore checks;
    private final GenerationStore generation;
    private final JobStore jobs;
    private final AiGateway ai;
    private final AiStore aiStore;
    private final CategoryStore categories;
    private final JsonMapper json;

    public AnswerCheck(CheckStore checks, GenerationStore generation, JobStore jobs, AiGateway ai, AiStore aiStore,
            CategoryStore categories, JsonMapper json) {
        this.categories = categories;
        this.checks = checks;
        this.generation = generation;
        this.jobs = jobs;
        this.ai = ai;
        this.aiStore = aiStore;
        this.json = json;
    }

    record Payload(String requestId, List<String> questionIds) {
    }

    record Result(int checked, int skipped) {
    }

    Job enqueue(UUID requestId, List<UUID> questionIds, UUID by) {
        return jobs.enqueue(TYPE, "check:" + requestId + ":" + UUID.randomUUID(),
                json.writeValueAsString(new Payload(requestId.toString(), questionIds.stream().map(UUID::toString).toList())),
                3, by);
    }

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public void onGaveUp(UUID jobId, String payload, Job.Status status, String error) {
        UUID id = UUID.fromString(json.readTree(payload).path("requestId").asString());
        checks.finish(id, jobId, status == Job.Status.CANCELLED ? GenerationStore.Status.CANCELLED : GenerationStore.Status.FAILED,
                List.of(), status == Job.Status.CANCELLED ? "Cancelled." : error);
    }

    /**
     * Why the checker can't be used for questions written by {@code writerModelId}, or null. The same-provider
     * permission is the one that goes with the checker's choice (the exam category's, or the site-wide one).
     */
    String independence(AiStore.Choice choice, UUID writerModelId) {
        AiModel checker = choice.model();
        if (checker == null) {
            return "No model is chosen for checking questions in AI settings.";
        }
        if (checker.id().equals(writerModelId)) {
            return "The checking model is the model that wrote these questions. Choose a different one in AI settings.";
        }
        AiModel writer = writerModelId == null ? null : aiStore.model(writerModelId).orElse(null);
        if (writer != null && writer.provider() == checker.provider() && !choice.allowSameProvider()) {
            return "The checking model must come from a different provider from the writing model, unless AI settings allow"
                    + " the same provider.";
        }
        return null;
    }

    /** The evidence for one question, as the checker sees it: the live pages it cites, numbered E1, E2 … */
    List<CheckPrompts.Block> evidence(GenerationStore.Question q) {
        List<CheckStore.CitedPiece> pieces = checks.cited(q.evidence().stream().map(GenerationStore.Evidence::chunkId).toList());
        List<CheckPrompts.Block> out = new ArrayList<>();
        int n = 1;
        for (CheckStore.CitedPiece p : pieces) {
            String pages = p.pageFrom() == p.pageTo() ? "p. " + p.pageFrom() : "pp. " + p.pageFrom() + "–" + p.pageTo();
            out.add(new CheckPrompts.Block("E" + n++, p.title() + ", " + pages, p.text()));
        }
        return out;
    }

    @Override
    public String run(JobContext context) throws Exception {
        var payload = json.readTree(context.payload());
        UUID id = UUID.fromString(payload.path("requestId").asString());
        List<UUID> ids = new ArrayList<>();
        payload.path("questionIds").forEach(n -> ids.add(UUID.fromString(n.asString())));
        GenerationStore.Request r = generation.request(id)
                .orElseThrow(() -> new PermanentJobFailure("The request no longer exists."));
        GenerationStore.NodeInfo node = generation.node(r.nodeId()).orElseThrow();
        AiStore.Choice choice = aiStore.choice(AiTask.VALIDATION, node.categoryId());
        AiModel model = choice.model();
        String refused = independence(choice, r.modelId());
        if (refused != null) {
            throw new PermanentJobFailure(refused);
        }
        AiModel writer = r.modelId() == null ? null : aiStore.model(r.modelId()).orElse(null);
        boolean sameProvider = writer != null && writer.provider() == model.provider();
        checks.running(id, context.jobId());

        String system = CheckPrompts.system(node.subject(), node.level());
        String categoryNote = categories.note(node.categoryId(), true).orElse(null);
        TreeMap<String, Integer> problems = new TreeMap<>();
        List<String> warnings = new ArrayList<>();
        int done = 0;
        int skipped = 0;
        context.progress(0, ids.size());
        for (UUID qid : ids) {
            if (context.cancelRequested()) {
                checks.finish(id, context.jobId(), GenerationStore.Status.CANCELLED, summary(warnings, problems), null);
                return json.writeValueAsString(new Result(done, skipped));
            }
            GenerationStore.Question q = generation.question(qid).filter(x -> x.requestId().equals(id)).orElse(null);
            if (q == null || !"DRAFT".equals(q.status())) {
                skipped++;
                continue;
            }
            if (checks.checkedBy(qid, context.jobId())) {
                done++;
                continue;
            }
            List<CheckPrompts.Block> ev = evidence(q);
            String evidenceText = String.join("\n", ev.stream().map(CheckPrompts.Block::text).toList());
            Verdict.Reply reply;
            Verdict.Result result;
            if (ev.isEmpty()) {
                // nothing to check against: no AI call
                reply = new Verdict.Reply(null, null, null, null, List.of());
                result = new Verdict.Result("INSUFFICIENT_EVIDENCE", false, false,
                        List.of("The pages this question cites were removed or re-indexed. Write it again or check it by hand."));
            } else {
                String text;
                try {
                    text = ai.complete(AiTask.VALIDATION, node.categoryId(), new AiProvider.CompletionRequest(system,
                            CheckPrompts.request(q.question(), q.options(), ev, categoryNote), OUTPUT_TOKENS, true, null),
                            context.jobId()).text();
                } catch (AiUnavailable | AiCallException e) {
                    if (e instanceof AiCallException c && c.retryable()) {
                        throw new IllegalStateException(c.getMessage(), c);
                    }
                    if (checks.countByJob(context.jobId()) == 0) {
                        throw new PermanentJobFailure(e.getMessage());
                    }
                    warnings.add("Stopped early: " + e.getMessage());
                    break;
                }
                reply = Verdict.parse(json, text, q.options().size());
                if (reply == null) {
                    problems.merge("the checker's reply wasn't usable", 1, Integer::sum);
                    continue;
                }
                result = Verdict.decide(q.correct(), reply, evidenceText, q.warnings());
            }
            checks.insert(new CheckStore.NewReport(qid, id, context.jobId(), model.id(), model.displayName(),
                    model.provider().name(), r.modelName(), sameProvider, q.correct(), reply, result));
            done++;
            context.progress(done, ids.size());
        }
        checks.finish(id, context.jobId(), GenerationStore.Status.COMPLETED, summary(warnings, problems), null);
        return json.writeValueAsString(new Result(done, skipped));
    }

    private static List<String> summary(List<String> warnings, TreeMap<String, Integer> problems) {
        List<String> out = new ArrayList<>(warnings);
        problems.forEach((why, n) -> out.add("Not checked (" + n + "): " + why + ". Check those again."));
        return out;
    }
}
