package com.leenex.exam.knowledge.autopilot;

import com.leenex.exam.knowledge.ai.AiStore;
import com.leenex.exam.knowledge.ai.AiTask;
import com.leenex.exam.knowledge.bank.CatalogClient;
import com.leenex.exam.knowledge.generation.GenerationService;
import com.leenex.exam.knowledge.generation.GenerationStore;
import com.leenex.exam.knowledge.graph.GraphStore;
import com.leenex.exam.knowledge.graph.Names;
import com.leenex.exam.knowledge.jobs.Job;
import com.leenex.exam.knowledge.jobs.JobStore;
import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Book autopilot: turns an approved, indexed book into an exam with questions waiting for review.
 *
 * <p>Plan: each approved chapter becomes a module, and each of its approved topics an exam topic (a chapter without
 * approved topics becomes one topic itself). A chapter's "Introduction" isn't a topic of its own. Every exam topic is
 * matched to its knowledge-map node, which is where the evidence for writing comes from.
 */
@Service
public class AutopilotService {

    public static final String JOB_TYPE = "AUTOPILOT";

    /** {@code figures}: picture questions per topic from the book's own figures (0 for none). */
    public record Settings(int perTopic, int simple, int medium, int hard, int publicPercent, int figures) {

        public Settings {
            if (figures < 0 || figures > 5) {
                throw GenerationService.invalid("figures", "must be 0 to 5");
            }
            if (perTopic < 1 || perTopic > 30) {
                throw GenerationService.invalid("perTopic", "must be 1 to 30");
            }
            if (simple < 0 || medium < 0 || hard < 0 || simple + medium + hard != 100) {
                throw GenerationService.invalid("mix", "Simple, Medium and Hard must add up to 100");
            }
            if (publicPercent < 0 || publicPercent > 100) {
                throw GenerationService.invalid("publicPercent", "must be 0 to 100");
            }
        }

        /** How many questions of each difficulty one topic gets: rounded, with the rest going to the largest share. */
        public Map<String, Integer> split() {
            int s = Math.round(perTopic * simple / 100f);
            int m = Math.round(perTopic * medium / 100f);
            int h = Math.round(perTopic * hard / 100f);
            int diff = perTopic - s - m - h;
            if (simple >= medium && simple >= hard) {
                s += diff;
            } else if (medium >= hard) {
                m += diff;
            } else {
                h += diff;
            }
            Map<String, Integer> out = new LinkedHashMap<>();
            if (s > 0) {
                out.put("SIMPLE", s);
            }
            if (m > 0) {
                out.put("MEDIUM", m);
            }
            if (h > 0) {
                out.put("HARD", h);
            }
            return out;
        }
    }

    public record StartInput(UUID materialId, UUID categoryId, String newCategoryName, String examTitle, Settings settings) {
    }

    public record PlannedTopic(UUID sectionId, String chapter, String topic, UUID nodeId, String note) {
    }

    public record Preview(String material, int chapters, int topics, int skipped, int questions, BigDecimal writingCostUsd,
            boolean free, List<PlannedTopic> plan, List<String> blockers, List<String> notes) {
    }

    public record Totals(int topics, int done, int failed, int skipped, int written, int sentPublic, int sentMain,
            int notSent) {
    }

    public record Detail(AutopilotStore.Run run, Totals totals, List<AutopilotStore.Topic> topics) {
    }

    private record Book(UUID materialId, String title, UUID versionId, UUID curriculumId, String subject, UUID categoryId,
            String approval, String status, int chunks, boolean pdf) {
    }

    private record Section(UUID id, UUID parentId, int level, String title) {
    }

    private final JdbcClient jdbc;
    private final AutopilotStore store;
    private final GraphStore graph;
    private final GenerationService generation;
    private final AiStore ai;
    private final CatalogClient catalog;
    private final CatalogAdmin catalogAdmin;
    private final JobStore jobs;
    private final TransactionTemplate tx;
    private final JsonMapper json;

    public AutopilotService(JdbcClient jdbc, AutopilotStore store, GraphStore graph, GenerationService generation, AiStore ai,
            CatalogClient catalog, CatalogAdmin catalogAdmin, JobStore jobs, TransactionTemplate tx, JsonMapper json) {
        this.jdbc = jdbc;
        this.store = store;
        this.graph = graph;
        this.generation = generation;
        this.ai = ai;
        this.catalog = catalog;
        this.catalogAdmin = catalogAdmin;
        this.jobs = jobs;
        this.tx = tx;
        this.json = json;
    }

    public Preview preview(UUID materialId, Settings settings) {
        Book book = book(materialId);
        List<PlannedTopic> plan = plan(book);
        List<String> blockers = blockers(book, plan);
        List<String> notes = new ArrayList<>();
        int usable = (int) plan.stream().filter(p -> p.nodeId() != null).count();
        BigDecimal cost = BigDecimal.ZERO;
        boolean free = true;
        PlannedTopic first = plan.stream().filter(p -> p.nodeId() != null).findFirst().orElse(null);
        if (first != null && blockers.isEmpty()) {
            for (Map.Entry<String, Integer> e : settings.split().entrySet()) {
                GenerationService.Preview p = generation.preview(new GenerationService.Input(first.nodeId(),
                        GenerationStore.Mode.NEW, null, e.getValue(), e.getKey(), book.subject(), first.chapter(),
                        first.topic(), null, null));
                cost = cost.add(p.costUsd() == null ? BigDecimal.ZERO : p.costUsd());
                free &= p.free();
                if (p.blockedReason() != null && !blockers.contains(p.blockedReason())) {
                    notes.add("Writing may stop: " + p.blockedReason());
                }
            }
            cost = cost.multiply(BigDecimal.valueOf(usable));
            notes.add("The cost shown is for writing, estimated from the first topic. Checking every answer adds about"
                    + " as much again. Budgets in AI settings stop paid calls at their limit.");
        }
        if (settings.figures() > 0) {
            notes.add(book.pdf()
                    ? "Up to " + settings.figures() + " picture question(s) per topic are made from the book's own figures"
                            + " and captions, free and without AI, where a topic's pages have figures. They come on top of"
                            + " the questions above and are checked the same way."
                    : "Picture questions need a PDF book; this file has none, so none will be made.");
        }
        int chapters = (int) plan.stream().map(PlannedTopic::chapter).distinct().count();
        return new Preview(book.title(), chapters, usable, plan.size() - usable, usable * settings.perTopic(), cost, free,
                plan, blockers, notes);
    }

    /**
     * Creates the catalogue side with the admin's token ({@code bearer}, used for this request only), then queues the
     * run. If the catalogue refuses part way, what was already made stays (it can be deleted in the catalogue).
     */
    public Detail start(StartInput in, String bearer, UUID by) {
        if (in.examTitle() == null || in.examTitle().strip().length() < 2 || in.examTitle().strip().length() > 160) {
            throw GenerationService.invalid("examTitle", "must be 2 to 160 characters");
        }
        if ((in.categoryId() == null) == (in.newCategoryName() == null || in.newCategoryName().isBlank())) {
            throw GenerationService.invalid("categoryId", "choose a category or give a name for a new one");
        }
        Book book = book(in.materialId());
        List<PlannedTopic> plan = plan(book);
        List<String> blockers = blockers(book, plan);
        if (!blockers.isEmpty()) {
            throw new ApiException(ProblemCode.CONFLICT, blockers.getFirst(), Map.of("blockers", blockers));
        }
        String title = in.examTitle().strip();
        UUID categoryId = in.categoryId() != null ? in.categoryId()
                : catalogAdmin.createCategory(bearer, in.newCategoryName().strip(), slug(in.newCategoryName()));
        UUID subjectId = catalogAdmin.createSubject(bearer, cap(book.subject(), 160));
        UUID examId = catalogAdmin.createExam(bearer, title, slug(title), categoryId, subjectId,
                cap("Made from " + book.title() + " by the book autopilot. Every question is reviewed before students see it.",
                        300));
        Map<String, UUID> modules = new LinkedHashMap<>();
        Map<UUID, Set<String>> topicNames = new LinkedHashMap<>();
        List<AutopilotStore.NewTopic> topics = new ArrayList<>();
        for (PlannedTopic p : plan) {
            UUID moduleId = modules.get(p.chapter());
            if (moduleId == null) {
                moduleId = catalogAdmin.createModule(bearer, subjectId, cap(p.chapter(), 160), modules.size());
                modules.put(p.chapter(), moduleId);
            }
            String name = unique(cap(p.topic(), 150), topicNames.computeIfAbsent(moduleId, k -> new HashSet<>()));
            UUID topicId = catalogAdmin.createTopic(bearer, moduleId, name, topics.size());
            topics.add(new AutopilotStore.NewTopic(p.sectionId(), p.nodeId(), moduleId, cap(p.chapter(), 160), topicId, name,
                    p.nodeId() == null ? AutopilotStore.Stage.SKIPPED : AutopilotStore.Stage.WAITING, p.note()));
        }
        Settings s = in.settings();
        UUID runId = UUID.randomUUID();
        tx.executeWithoutResult(t -> {
            store.insertRun(new AutopilotStore.Run(runId, book.materialId(), book.versionId(), book.curriculumId(),
                    categoryId, examId, title, subjectId, s.perTopic(), s.simple(), s.medium(), s.hard(), s.publicPercent(),
                    s.figures(), AutopilotStore.Status.RUNNING, null, null, by, null, null));
            store.insertTopics(runId, topics);
            // The book's curriculum joins the exam's category when it has none yet (the category workspace shows it).
            jdbc.sql("UPDATE curriculum SET category_id = :c WHERE id = :id AND category_id IS NULL")
                    .param("c", categoryId).param("id", book.curriculumId()).update();
            Job job = jobs.enqueue(JOB_TYPE, "autopilot:" + runId, json.writeValueAsString(Map.of("runId", runId)), 5, by);
            store.setJob(runId, job.id());
        });
        return detail(runId);
    }

    public Detail detail(UUID runId) {
        AutopilotStore.Run run = store.run(runId)
                .orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "Autopilot run not found."));
        List<AutopilotStore.Topic> topics = store.topics(runId);
        return new Detail(run, totals(topics), topics);
    }

    public List<Detail> list(UUID materialId) {
        return store.runs(materialId).stream().map(r -> {
            List<AutopilotStore.Topic> topics = store.topics(r.id());
            return new Detail(r, totals(topics), List.of());
        }).toList();
    }

    public Detail cancel(UUID runId) {
        AutopilotStore.Run run = detail(runId).run();
        if (run.status() == AutopilotStore.Status.RUNNING) {
            if (run.jobId() != null) {
                jobs.cancel(run.jobId());
            }
            store.finish(runId, AutopilotStore.Status.CANCELLED, "Cancelled. Questions already sent stay in the banks.");
        }
        return detail(runId);
    }

    static Totals totals(List<AutopilotStore.Topic> topics) {
        int done = 0, failed = 0, skipped = 0, written = 0, pub = 0, main = 0, not = 0;
        for (AutopilotStore.Topic t : topics) {
            switch (t.stage()) {
                case DONE -> done++;
                case FAILED -> failed++;
                case SKIPPED -> skipped++;
                default -> {
                }
            }
            written += t.written();
            pub += t.sentPublic();
            main += t.sentMain();
            not += t.notSent();
        }
        return new Totals(topics.size(), done, failed, skipped, written, pub, main, not);
    }

    private Book book(UUID materialId) {
        return jdbc.sql("""
                        SELECT m.id, m.title, v.id AS version_id, m.curriculum_id, c.subject, c.category_id,
                               m.approval_status, m.status,
                               (SELECT count(*) FROM chunk k WHERE k.version_id = v.id) AS chunks, v.file_type = 'PDF' AS pdf
                          FROM material m JOIN material_version v ON v.material_id = m.id AND v.version_no = m.current_version_no
                          JOIN curriculum c ON c.id = m.curriculum_id
                         WHERE m.id = :id""")
                .param("id", materialId)
                .query((rs, i) -> new Book(rs.getObject("id", UUID.class), rs.getString("title"),
                        rs.getObject("version_id", UUID.class), rs.getObject("curriculum_id", UUID.class),
                        rs.getString("subject"), rs.getObject("category_id", UUID.class), rs.getString("approval_status"),
                        rs.getString("status"), rs.getInt("chunks"), rs.getBoolean("pdf")))
                .optional().orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "Material not found."));
    }

    private List<String> blockers(Book book, List<PlannedTopic> plan) {
        List<String> out = new ArrayList<>();
        if (!"ACTIVE".equals(book.status()) || !"APPROVED".equals(book.approval())) {
            out.add("Approve the material first (its chapters and topics, then the material).");
        } else if (book.chunks() == 0) {
            out.add("The material isn't indexed yet. Wait a moment, or choose Index again on the material.");
        }
        if (plan.stream().noneMatch(p -> p.nodeId() != null)) {
            out.add("No approved topic of this book is on the knowledge map yet. Wait for indexing to finish.");
        }
        if (ai.choice(AiTask.GENERATION, book.categoryId()).model() == null) {
            out.add("Choose a model for writing questions in AI settings.");
        }
        if (ai.choice(AiTask.VALIDATION, book.categoryId()).model() == null) {
            out.add("Choose a model for checking answers in AI settings.");
        }
        if (!catalog.configured()) {
            out.add("Sending to the question bank isn't set up on this server (KNOWLEDGE_SERVICE_CLIENT_SECRET).");
        }
        return out;
    }

    /** Approved chapters with their approved topics, in book order, matched to knowledge-map nodes. */
    private List<PlannedTopic> plan(Book book) {
        List<Section> sections = jdbc.sql("""
                        SELECT id, parent_id, level, title FROM document_section
                         WHERE version_id = :v AND review_status = 'APPROVED' ORDER BY position""")
                .param("v", book.versionId())
                .query((rs, i) -> new Section(rs.getObject("id", UUID.class), rs.getObject("parent_id", UUID.class),
                        rs.getInt("level"), rs.getString("title")))
                .list();
        List<PlannedTopic> out = new ArrayList<>();
        for (Section chapter : sections.stream().filter(s -> s.level() == 1).toList()) {
            String chapterName = Names.withoutNumbering(chapter.title());
            List<Section> children = sections.stream()
                    .filter(s -> s.level() == 2 && chapter.id().equals(s.parentId()) && !introduction(s.title()))
                    .toList();
            if (children.isEmpty()) {
                out.add(planned(book, chapter, chapterName));
            } else {
                for (Section child : children) {
                    out.add(planned(book, child, chapterName));
                }
            }
        }
        return out;
    }

    private PlannedTopic planned(Book book, Section s, String chapterName) {
        UUID node = graph.nodeByKey(book.curriculumId(), GraphStore.Kind.ofLevel(s.level()), Names.key(s.title()))
                .filter(n -> n.status() == GraphStore.Status.APPROVED).map(GraphStore.Node::id).orElse(null);
        return new PlannedTopic(s.id(), chapterName, Names.withoutNumbering(s.title()), node,
                node == null ? "Not on the knowledge map (approved and indexed), so nothing to write from." : null);
    }

    private static boolean introduction(String title) {
        String k = Names.key(title);
        return k.equals("introduction") || k.equals("overview");
    }

    static String slug(String text) {
        String s = Normalizer.normalize(text, Normalizer.Form.NFKD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        if (s.length() > 60) {
            s = s.substring(0, 60).replaceAll("-+$", "");
        }
        String suffix = Integer.toHexString(ThreadLocalRandom.current().nextInt(0x10000, 0x100000));
        return (s.isEmpty() ? "exam" : s) + "-" + suffix;
    }

    private static String cap(String s, int max) {
        String t = s == null ? "" : s.strip();
        return t.length() <= max ? t : t.substring(0, max).strip();
    }

    private static String unique(String name, Set<String> taken) {
        String n = name.length() < 2 ? name + " topic" : name;
        String candidate = n;
        for (int i = 2; !taken.add(candidate.toLowerCase(Locale.ROOT)); i++) {
            candidate = cap(n, 145) + " (" + i + ")";
        }
        return candidate;
    }
}
