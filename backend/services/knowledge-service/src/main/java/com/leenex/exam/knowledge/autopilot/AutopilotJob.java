package com.leenex.exam.knowledge.autopilot;

import com.leenex.exam.knowledge.bank.CatalogClient;
import com.leenex.exam.knowledge.documents.FigureFinder;
import com.leenex.exam.knowledge.bank.SendService;
import com.leenex.exam.knowledge.generation.GenerationService;
import com.leenex.exam.knowledge.generation.GenerationStore;
import com.leenex.exam.knowledge.jobs.ContinueLater;
import com.leenex.exam.knowledge.jobs.Job;
import com.leenex.exam.knowledge.jobs.JobContext;
import com.leenex.exam.knowledge.jobs.JobHandler;
import com.leenex.exam.knowledge.jobs.PermanentJobFailure;
import com.leenex.exam.knowledge.validation.CheckService;
import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Moves an autopilot run forward a step at a time, then goes back to the queue ({@link ContinueLater}) until every
 * topic is finished. Per topic: write (one request per difficulty) → check every answer with the second model → send
 * the ready ones, a share to the Free Public bank and the rest to the Main bank, as drafts. At most {@link #ACTIVE}
 * topics are in progress at once, so a big book doesn't flood the queue. Each step only reads what earlier steps
 * stored, so running a step again after a crash does no harm.
 */
@Component
public class AutopilotJob implements JobHandler {

    private static final Logger log = LoggerFactory.getLogger(AutopilotJob.class);
    static final int ACTIVE = 3;
    static final Duration TICK = Duration.ofSeconds(5);

    private final AutopilotStore store;
    private final FigureQuestions figureQuestions;
    private final FigureFinder figures;
    private final GenerationService generation;
    private final CheckService checks;
    private final SendService send;
    private final JsonMapper json;
    private final JdbcClient jdbc;

    public AutopilotJob(AutopilotStore store, FigureQuestions figureQuestions, FigureFinder figures,
            GenerationService generation, CheckService checks, SendService send, JsonMapper json, JdbcClient jdbc) {
        this.store = store;
        this.figureQuestions = figureQuestions;
        this.figures = figures;
        this.generation = generation;
        this.checks = checks;
        this.send = send;
        this.json = json;
        this.jdbc = jdbc;
    }

    @Override
    public String type() {
        return AutopilotService.JOB_TYPE;
    }

    @Override
    public String run(JobContext context) throws java.io.IOException {
        UUID runId = UUID.fromString(json.readTree(context.payload()).path("runId").asString());
        AutopilotStore.Run run = store.run(runId).orElseThrow(() -> new PermanentJobFailure("The run no longer exists."));
        if (run.status() != AutopilotStore.Status.RUNNING) {
            return null;
        }
        if (run.figuresPerTopic() > 0 && !figuresFound(run.versionId())) {
            figures.find(run.versionId(), context::cancelRequested); // once per book; a few minutes for a big one
            throw new ContinueLater(Duration.ZERO);
        }
        List<AutopilotStore.Topic> topics = store.topics(runId);
        for (AutopilotStore.Topic t : topics) {
            try {
                switch (t.stage()) {
                    case WRITING -> afterWriting(t);
                    case CHECKING -> afterChecking(t);
                    case SENDING -> sendTopic(run, t);
                    default -> {
                    }
                }
            } catch (CatalogClient.Unavailable e) {
                throw e; // the question bank is down: try this step again later (counts as an attempt)
            } catch (ApiException | CatalogClient.Refused e) {
                store.stage(t.id(), AutopilotStore.Stage.FAILED, null, e.getMessage());
            }
        }
        topics = store.topics(runId);
        long active = topics.stream().filter(t -> t.stage().active()).count();
        for (AutopilotStore.Topic t : topics) {
            if (active >= ACTIVE) {
                break;
            }
            if (t.stage() == AutopilotStore.Stage.WAITING) {
                startWriting(run, t);
                active++;
            }
        }
        topics = store.topics(runId);
        int finished = (int) topics.stream().filter(t -> t.stage().finished()).count();
        context.progress(finished, topics.size());
        if (finished < topics.size()) {
            throw new ContinueLater(TICK);
        }
        AutopilotService.Totals totals = AutopilotService.totals(topics);
        boolean nothing = totals.done() == 0 && totals.failed() > 0;
        store.finish(runId, nothing ? AutopilotStore.Status.FAILED : AutopilotStore.Status.COMPLETED,
                totals.failed() == 0 ? null : totals.failed() + " of " + totals.topics() + " topics failed; see each topic's note.");
        return json.writeValueAsString(totals);
    }

    @Override
    public void onGaveUp(UUID jobId, String payload, Job.Status status, String error) {
        UUID runId = UUID.fromString(json.readTree(payload).path("runId").asString());
        store.finish(runId, status == Job.Status.CANCELLED ? AutopilotStore.Status.CANCELLED : AutopilotStore.Status.FAILED,
                status == Job.Status.CANCELLED ? "Cancelled. Questions already sent stay in the banks." : error);
    }

    /**
     * Starts the topic's writing. Each started request is recorded at once, so a crash part way (and the job's retry)
     * never starts the same writing twice; a topic already WRITING isn't started again.
     */
    private void startWriting(AutopilotStore.Run run, AutopilotStore.Topic t) {
        AutopilotService.Settings s = new AutopilotService.Settings(run.perTopic(), run.mixSimple(), run.mixMedium(),
                run.mixHard(), run.publicPercent(), run.figuresPerTopic());
        List<UUID> requests = new ArrayList<>();
        try {
            for (Map.Entry<String, Integer> e : s.split().entrySet()) {
                GenerationService.Detail d = generation.start(new GenerationService.Input(t.nodeId(),
                        GenerationStore.Mode.NEW, null, e.getValue(), e.getKey(), null, t.moduleTitle(), t.topicTitle(), null,
                        new GenerationStore.Target(run.examId(), run.examTitle(), t.topicId(), t.topicTitle(), "OTHER")),
                        run.createdBy());
                requests.add(d.request().id());
                store.writing(t.id(), requests);
            }
        } catch (ApiException e) {
            if (requests.isEmpty()) {
                store.stage(t.id(), AutopilotStore.Stage.FAILED, null, e.getMessage());
                return;
            }
            log.info("Autopilot topic {}: only some difficulties started: {}", t.id(), e.getMessage());
        }
        if (run.figuresPerTopic() > 0) {
            try {
                UUID figures = figureQuestions.make(run, t, run.figuresPerTopic(), run.createdBy());
                if (figures != null) {
                    requests.add(figures);
                }
            } catch (RuntimeException e) {
                // pictures are extra: the topic goes on without them
                log.warn("Autopilot topic {}: picture questions skipped: {}", t.id(), e.toString());
            }
        }
        if (requests.isEmpty()) {
            store.stage(t.id(), AutopilotStore.Stage.FAILED, null, "Nothing could be started for this topic.");
            return;
        }
        store.writing(t.id(), requests);
    }

    private void afterWriting(AutopilotStore.Topic t) {
        List<GenerationService.Detail> details = details(t);
        if (details.stream().anyMatch(d -> running(d.request().status()))) {
            return;
        }
        int written = details.stream().mapToInt(d -> d.questions().size()).sum();
        if (written == 0) {
            String why = details.stream().map(d -> d.request().error() != null ? d.request().error()
                    : String.join(" ", d.request().warnings())).filter(x -> !x.isBlank()).findFirst()
                    .orElse("Nothing could be written from this topic's pages.");
            store.stage(t.id(), AutopilotStore.Stage.FAILED, 0, why);
            return;
        }
        for (GenerationService.Detail d : details) {
            if (!d.questions().isEmpty()) {
                checks.start(d.request().id(), CheckService.Scope.UNCHECKED, null, d.request().createdBy());
            }
        }
        store.stage(t.id(), AutopilotStore.Stage.CHECKING, written, null);
    }

    private void afterChecking(AutopilotStore.Topic t) {
        List<GenerationService.Detail> details = details(t);
        boolean checking = details.stream().anyMatch(d -> d.request().check() != null && d.request().check().status() != null
                && running(d.request().check().status()));
        if (!checking) {
            store.stage(t.id(), AutopilotStore.Stage.SENDING, null, null);
        }
    }

    /**
     * Sends the drafts that are ready: the first {@code publicPercent}% (spread over the difficulties) to the Free
     * Public bank, the rest to the Main bank. Drafts that aren't ready (the checker disagreed, or couldn't confirm) stay
     * in the request for an admin to decide.
     */
    private void sendTopic(AutopilotStore.Run run, AutopilotStore.Topic t) {
        List<GenerationService.Detail> details = details(t);
        List<GenerationStore.Question> ready = new ArrayList<>();
        int notReady = 0;
        for (GenerationService.Detail d : details) {
            for (GenerationStore.Question q : d.questions()) {
                if ("SENT".equals(q.status())) {
                    continue;
                }
                if (q.sendBlocker() == null) {
                    ready.add(q);
                } else if (!"REJECTED".equals(q.status())) {
                    notReady++;
                }
            }
        }
        ready.sort(Comparator.comparing(GenerationStore.Question::difficulty).thenComparingInt(GenerationStore.Question::position));
        int already = (int) details.stream().flatMap(d -> d.questions().stream()).filter(q -> "SENT".equals(q.status())).count();
        int total = ready.size() + already;
        int publicTarget = Math.round(total * run.publicPercent() / 100f);
        int publicSent = (int) details.stream().flatMap(d -> d.questions().stream())
                .filter(q -> "SENT".equals(q.status()) && "TRIAL".equals(q.sentBank())).count();
        int mainSent = already - publicSent;
        // every n-th ready draft goes public, so each difficulty is represented in the Free Public bank
        int stillPublic = Math.max(0, publicTarget - publicSent);
        double every = stillPublic == 0 ? Double.MAX_VALUE : (double) ready.size() / stillPublic;
        List<GenerationStore.Question> toPublic = new ArrayList<>();
        List<GenerationStore.Question> toMain = new ArrayList<>();
        double next = 0;
        for (int i = 0; i < ready.size(); i++) {
            if (toPublic.size() < stillPublic && i >= Math.floor(next)) {
                toPublic.add(ready.get(i));
                next += every;
            } else {
                toMain.add(ready.get(i));
            }
        }
        List<String> problems = new ArrayList<>();
        publicSent += sendAll(t, toPublic, "TRIAL", run.createdBy(), problems);
        mainSent += sendAll(t, toMain, "MAIN", run.createdBy(), problems);
        String note = notReady == 0 && problems.isEmpty() ? null
                : (notReady > 0 ? notReady + " not sent: the checker didn't confirm the answer; decide them on the writing"
                        + " request. " : "") + String.join(" ", problems);
        store.sent(t.id(), publicSent, mainSent, notReady, note == null ? null : note.strip());
    }

    private int sendAll(AutopilotStore.Topic t, List<GenerationStore.Question> questions, String bank, UUID by,
            List<String> problems) {
        int sent = 0;
        for (UUID requestId : t.requestIds()) {
            List<UUID> ids = questions.stream().filter(q -> q.requestId().equals(requestId))
                    .map(GenerationStore.Question::id).toList();
            if (ids.isEmpty()) {
                continue;
            }
            SendService.Result r;
            try {
                r = send.send(requestId, ids, t.topicId(), bank, by);
            } catch (ApiException e) {
                if (e.code() == ProblemCode.SERVICE_UNAVAILABLE) {
                    throw new CatalogClient.Unavailable(e.getMessage()); // try the step again later
                }
                problems.add(e.getMessage()); // this request's questions stay; the topic's others still go
                continue;
            }
            sent += r.sent();
            if (r.stoppedBecause() != null) {
                problems.add(r.stoppedBecause());
            }
        }
        return sent;
    }

    private boolean figuresFound(UUID versionId) {
        return Boolean.TRUE.equals(jdbc.sql("SELECT figures_found_at IS NOT NULL FROM material_version WHERE id = :v")
                .param("v", versionId).query(Boolean.class).single());
    }

    private List<GenerationService.Detail> details(AutopilotStore.Topic t) {
        return t.requestIds().stream().map(generation::detail).toList();
    }

    private static boolean running(Object status) {
        String s = String.valueOf(status);
        return s.equals("QUEUED") || s.equals("RUNNING");
    }
}
