package com.leenex.exam.knowledge.syllabus;

import com.leenex.exam.knowledge.ai.AiGateway;
import com.leenex.exam.knowledge.ai.AiModel;
import com.leenex.exam.knowledge.ai.AiStore;
import com.leenex.exam.knowledge.ai.AiTask;
import com.leenex.exam.knowledge.ai.CostCheck;
import com.leenex.exam.knowledge.jobs.JobStore;
import com.leenex.exam.knowledge.packages.ContentAdmin;
import com.leenex.exam.knowledge.prompts.PromptService;
import com.leenex.exam.knowledge.prompts.PromptVariables;
import com.leenex.exam.platform.web.UuidV7;
import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Chapters and subtopics from a syllabus (9 Dec 2026). {@link #plan} says what a run would read and cost;
 * {@link #start} freezes the texts and queues one AI call ({@link SyllabusTreeJob}); {@link #preview} compares the
 * outline with the lesson tree; {@link #apply} adds the items the admin ticked, as drafts, and keeps each subtopic's
 * learning outcomes for writing its lessons. Nothing reaches the tree without the admin applying it.
 */
@Service
public class SyllabusTreeService {

    static final int DEFAULT_MAX_TOKENS = 16_000;

    public record RunInput(UUID categoryId, UUID parentNodeId, UUID materialId, Integer pageFrom, Integer pageTo,
                           String instructions) {
    }

    public record Plan(String materialTitle, int pageFrom, int pageTo, int pages, int syllabusChars, String promptName,
                       int promptVersion, int tokensIn, int tokensOut, String model, boolean free, BigDecimal costUsd,
                       BigDecimal monthLeftUsd, BigDecimal dayLeftUsd, String blockedReason) {
    }

    public record Run(UUID id, UUID categoryId, UUID parentNodeId, UUID materialId, String materialTitle, int versionNo,
                      Integer pageFrom, Integer pageTo, String instructions, String promptName, int promptVersion,
                      String status, JsonNode output, JsonNode validation, Integer tokensIn, Integer tokensOut,
                      BigDecimal costUsd, String model, String error, OffsetDateTime createdAt,
                      OffsetDateTime finishedAt, OffsetDateTime appliedAt) {
    }

    /**
     * An item of the outline and where it would go: EXISTS (an item has this id already), MATCH (an item made by hand
     * in its place has the same title or number, and takes the id) or NEW.
     */
    public record PreviewItem(String number, String parentNumber, String title, boolean found, List<Outcome> outcomes,
                              String match, UUID nodeId, String nodeTitle) {
    }

    public record Outcome(String id, String text, boolean found) {
    }

    public record Preview(UUID runId, String chapterLevel, String subtopicLevel, List<PreviewItem> items) {
    }

    public record Applied(int created, int linked, int retitled, int unchanged, int subtopicsWithOutcomes) {
    }

    private record Prepared(PromptService.Summary prompt, PromptService.Version version, String system, String user,
                            SyllabusText.Text text, int maxTokens) {
    }

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final SyllabusText syllabi;
    private final PromptService prompts;
    private final ContentAdmin content;
    private final AiStore ai;
    private final CostCheck costs;
    private final JobStore jobs;
    private final TransactionTemplate tx;

    public SyllabusTreeService(JdbcClient jdbc, JsonMapper json, SyllabusText syllabi, PromptService prompts,
                               ContentAdmin content, AiStore ai, CostCheck costs, JobStore jobs, TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.json = json;
        this.syllabi = syllabi;
        this.prompts = prompts;
        this.content = content;
        this.ai = ai;
        this.costs = costs;
        this.jobs = jobs;
        this.tx = tx;
    }

    public List<SyllabusText.Syllabus> syllabi(UUID categoryId) {
        return syllabi.forCategory(categoryId);
    }

    // --- plan and start ---------------------------------------------------------------------------------------------

    public Plan plan(RunInput in, String bearer) {
        Prepared p = prepare(in, bearer);
        return plan(in.categoryId(), p);
    }

    public Run start(RunInput in, String bearer, UUID actor) {
        Prepared p = prepare(in, bearer);
        Plan plan = plan(in.categoryId(), p);
        if (plan.blockedReason() != null) {
            throw new ApiException(ProblemCode.CONFLICT, plan.blockedReason(), Map.of("plan", plan));
        }
        UUID id = UuidV7.generate();
        tx.executeWithoutResult(t -> {
            jdbc.sql("""
                    INSERT INTO syllabus_tree_run (id, category_id, parent_node_id, material_id, version_no,
                        material_title, page_from, page_to, instructions, prompt_id, prompt_version_id, system_text,
                        user_text, syllabus_chars, max_output_tokens, requested_by)
                    VALUES (:id, :c, :parent, :m, :v, :title, :from, :to, :instructions, :prompt, :version, :system,
                            :user, :chars, :tokens, :actor)""")
                    .param("id", id).param("c", in.categoryId()).param("parent", in.parentNodeId())
                    .param("m", p.text().syllabus().materialId()).param("v", p.text().syllabus().versionNo())
                    .param("title", p.text().syllabus().title()).param("from", p.text().pageFrom())
                    .param("to", p.text().pageTo()).param("instructions", blankToNull(in.instructions()))
                    .param("prompt", p.prompt().id()).param("version", p.version().id()).param("system", p.system())
                    .param("user", p.user()).param("chars", p.text().text().length()).param("tokens", p.maxTokens())
                    .param("actor", actor).update();
            UUID job = jobs.enqueue(SyllabusTreeJob.TYPE, "syllabus-tree:" + id,
                    json.writeValueAsString(Map.of("runId", id.toString())), 3, actor).id();
            jdbc.sql("UPDATE syllabus_tree_run SET job_id = :j WHERE id = :id").param("j", job).param("id", id).update();
        });
        return get(id);
    }

    private Prepared prepare(RunInput in, String bearer) {
        if (in.categoryId() == null || in.materialId() == null) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "Choose the category and its syllabus.");
        }
        String instructions = blankToNull(in.instructions());
        if (instructions != null && instructions.length() > 2000) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "Instructions are at most 2000 characters.");
        }
        ContentAdmin.Tree tree = content.tree(bearer, in.categoryId());
        checkParent(tree, in.parentNodeId());
        SyllabusText.Text text = syllabi.text(in.categoryId(), in.materialId(), in.pageFrom(), in.pageTo());
        PromptService.Resolution resolution = prompts.resolve(in.categoryId(), PromptService.TREE_SECTION, null, null,
                bearer);
        PromptService.Summary chosen = resolution.prompts().stream().map(PromptService.Resolved::chosen)
                .filter(Objects::nonNull).findFirst()
                .orElseThrow(() -> new ApiException(ProblemCode.CONFLICT, "No syllabus prompt is turned on. Turn one on"
                        + " in Prompts (section “syllabus-tree”)."));
        PromptService.Version v = prompts.version(chosen.id(), chosen.currentVersionId());
        Map<String, String> values = new HashMap<>();
        values.put("material_title", text.syllabus().title());
        values.put("instructions", instructions == null ? "" : "Instructions from the admin: " + instructions);
        values.put("syllabus", text.text());
        String system = PromptVariables.render(v.systemInstruction(), values);
        String user = PromptVariables.render(v.userTemplate(), values);
        if (!PromptVariables.used(v.systemInstruction(), v.userTemplate()).contains("syllabus")) {
            // the syllabus is always given, even when an edited prompt forgets {{syllabus}}
            user = user + "\n\n<syllabus>\n" + text.text() + "\n</syllabus>";
        }
        system = (system == null ? "" : system) + SyllabusOutline.CONTRACT;
        int maxTokens = v.maxOutputTokens() == null ? DEFAULT_MAX_TOKENS : v.maxOutputTokens();
        return new Prepared(chosen, v, system, user, text, maxTokens);
    }

    /** The chapters go in an item one level above the chapter level, or at the top when chapters are the top level. */
    private static void checkParent(ContentAdmin.Tree tree, UUID parentNodeId) {
        int chapterDepth = tree.chapterDepth();
        if (tree.deepest() <= chapterDepth) {
            throw new ApiException(ProblemCode.CONFLICT, "The tree needs a level below the chapters for the subtopics.");
        }
        if (chapterDepth == 0) {
            if (parentNodeId != null) {
                throw new ApiException(ProblemCode.VALIDATION_FAILED, "Chapters are the top level here; choose no parent.");
            }
            return;
        }
        Optional<ContentAdmin.TreeNode> parent = parentNodeId == null ? Optional.empty() : tree.node(parentNodeId);
        if (parent.isEmpty() || parent.get().depth() != chapterDepth - 1) {
            String name = tree.levels().stream().filter(l -> l.depth() == chapterDepth - 1).map(ContentAdmin.TreeLevel::name)
                    .findFirst().orElse("item");
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "Choose the " + name.toLowerCase() + " the chapters"
                    + " go in.");
        }
    }

    private Plan plan(UUID categoryId, Prepared p) {
        AiModel model = ai.choice(AiTask.GENERATION, categoryId).model();
        int in = AiGateway.estimateTokens(p.system()) + AiGateway.estimateTokens(p.user());
        CostCheck.Estimate e = costs.estimate(model, "writing", "No model is chosen for writing in AI settings.",
                "pages at once", in, p.maxTokens());
        String blocked = e.modelProblem() != null ? e.modelProblem() : e.budgetProblem();
        return new Plan(p.text().syllabus().title(), p.text().pageFrom(), p.text().pageTo(),
                p.text().pageTo() - p.text().pageFrom() + 1, p.text().text().length(), p.prompt().name(),
                p.version().number(), in, p.maxTokens(), model == null ? null : model.displayName(),
                model != null && model.free(), e.costUsd(), e.monthLeftUsd(), e.dayLeftUsd(), blocked);
    }

    // --- reading ------------------------------------------------------------------------------------------------------

    public Run get(UUID id) {
        return jdbc.sql(SELECT + " WHERE r.id = :id").param("id", id).query(this::row).optional()
                .orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "Syllabus run not found."));
    }

    public List<Run> forCategory(UUID categoryId) {
        return jdbc.sql(SELECT + " WHERE r.category_id = :c ORDER BY r.created_at DESC LIMIT 10")
                .param("c", categoryId).query(this::row).list();
    }

    public Run cancel(UUID id) {
        Run r = get(id);
        if (!"QUEUED".equals(r.status()) && !"RUNNING".equals(r.status())) {
            throw new ApiException(ProblemCode.CONFLICT, "This run has already finished.");
        }
        jdbc.sql("SELECT job_id FROM syllabus_tree_run WHERE id = :id").param("id", id).query(UUID.class).optional()
                .ifPresent(jobs::cancel);
        jdbc.sql("""
                UPDATE syllabus_tree_run SET status = 'CANCELLED', finished_at = now(), error = 'Cancelled.'
                 WHERE id = :id AND status = 'QUEUED'""").param("id", id).update();
        return get(id);
    }

    // --- preview and apply -------------------------------------------------------------------------------------------

    public Preview preview(UUID runId, String bearer) {
        Run run = succeeded(runId);
        ContentAdmin.Tree tree = content.tree(bearer, run.categoryId());
        return new Preview(runId, levelName(tree, tree.chapterDepth()), levelName(tree, tree.chapterDepth() + 1),
                items(run, tree));
    }

    /**
     * Adds the ticked items (an unticked chapter keeps its ticked subtopics out too) to the tree as drafts, matching
     * items made by hand, and keeps the learning outcomes of every subtopic added or matched. Safe to repeat.
     */
    public Applied apply(UUID runId, List<String> include, boolean keepTitles, String bearer, UUID actor) {
        Run run = succeeded(runId);
        if (include == null || include.isEmpty()) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "Tick at least one chapter or subtopic.");
        }
        ContentAdmin.Tree tree = content.tree(bearer, run.categoryId());
        checkParent(tree, run.parentNodeId());
        Set<String> ticked = Set.copyOf(include);
        List<PreviewItem> items = items(run, tree);
        Map<String, PreviewItem> chapters = new LinkedHashMap<>();
        items.stream().filter(i -> i.parentNumber() == null).forEach(i -> chapters.put(i.number(), i));
        List<ContentAdmin.ImportNode> nodes = new ArrayList<>();
        List<PreviewItem> subtopics = new ArrayList<>();
        for (PreviewItem i : items) {
            if (!ticked.contains(i.number())) {
                continue;
            }
            boolean isChapter = i.parentNumber() == null;
            if (!isChapter) {
                PreviewItem ch = chapters.get(i.parentNumber());
                if (ch == null || (!ticked.contains(ch.number()) && "NEW".equals(ch.match()))) {
                    continue; // its chapter isn't being added and isn't in the tree
                }
                if (!ticked.contains(ch.number()) && !"EXISTS".equals(ch.match())) {
                    // the chapter is in the tree by hand only: it takes its id so the subtopic can go under it
                    nodes.add(node(ch));
                    ticked = add(ticked, ch.number());
                }
                subtopics.add(i);
            }
            nodes.add(node(i));
        }
        if (nodes.isEmpty()) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "Nothing ticked can be added.");
        }
        ContentAdmin.TreeImported r = content.importNodes(bearer, run.categoryId(), run.parentNodeId(), nodes,
                keepTitles);
        tx.executeWithoutResult(t -> {
            for (PreviewItem st : subtopics) {
                jdbc.sql("DELETE FROM lesson_outcome WHERE category_id = :c AND subtopic_external_id = :s")
                        .param("c", run.categoryId()).param("s", st.number()).update();
                int position = 0;
                for (Outcome o : st.outcomes()) {
                    jdbc.sql("""
                            INSERT INTO lesson_outcome (category_id, subtopic_external_id, outcome_id, position, text,
                                                          chapter_external_id, subtopic_title, run_id)
                            VALUES (:c, :s, :o, :p, :t, :ch, :title, :run)""")
                            .param("c", run.categoryId()).param("s", st.number()).param("o", o.id())
                            .param("p", position++).param("t", o.text()).param("ch", st.parentNumber())
                            .param("title", st.title()).param("run", runId).update();
                }
            }
            jdbc.sql("UPDATE syllabus_tree_run SET applied_at = now(), applied_by = :a WHERE id = :id")
                    .param("a", actor).param("id", runId).update();
        });
        return new Applied(r.created(), r.linked() == null ? 0 : r.linked(), r.retitled(), r.unchanged(), subtopics.size());
    }

    private static Set<String> add(Set<String> set, String value) {
        Set<String> out = new java.util.HashSet<>(set);
        out.add(value);
        return Set.copyOf(out);
    }

    private static ContentAdmin.ImportNode node(PreviewItem i) {
        return new ContentAdmin.ImportNode(i.number(), i.parentNumber(), displayTitle(i),
                i.parentNumber() == null ? null : description(i.outcomes()),
                "MATCH".equals(i.match()) ? i.nodeId() : null);
    }

    /** "1. Cell structure" for a chapter, "1.1 The microscope in cell studies" for a subtopic. */
    static String displayTitle(PreviewItem i) {
        String t = i.parentNumber() == null ? i.number() + ". " + i.title() : i.number() + " " + i.title();
        return t.length() <= 200 ? t : t.substring(0, 200);
    }

    /** The learning outcomes as the subtopic's description (at most 2000 characters). */
    static String description(List<Outcome> outcomes) {
        if (outcomes.isEmpty()) {
            return null;
        }
        StringBuilder b = new StringBuilder("Learning outcomes:");
        for (Outcome o : outcomes) {
            String line = "\n• " + o.text();
            if (b.length() + line.length() > 2000) {
                b.append("\n…");
                break;
            }
            b.append(line);
        }
        return b.length() <= 2000 ? b.toString() : b.substring(0, 2000);
    }

    /** The outline in order (each chapter, then its subtopics) with where each item would go in the tree now. */
    private List<PreviewItem> items(Run run, ContentAdmin.Tree tree) {
        int chapterDepth = tree.chapterDepth();
        Map<String, ContentAdmin.TreeNode> byExternal = new HashMap<>();
        tree.nodes().stream().filter(n -> n.externalId() != null).forEach(n -> byExternal.put(n.externalId(), n));
        Set<UUID> taken = new java.util.HashSet<>();
        List<PreviewItem> out = new ArrayList<>();
        for (JsonNode ch : run.output().path("chapters")) {
            String number = ch.path("number").asString();
            String title = ch.path("title").asString();
            PreviewItem chapter = place(number, null, title, ch.path("found").asBoolean(), List.of(), byExternal, taken,
                    tree.nodes().stream().filter(n -> n.depth() == chapterDepth
                            && Objects.equals(n.parentId(), run.parentNodeId())).toList());
            out.add(chapter);
            UUID chapterNode = chapter.nodeId();
            for (JsonNode st : ch.path("subtopics")) {
                List<Outcome> outcomes = new ArrayList<>();
                st.path("outcomes").forEach(o -> outcomes.add(new Outcome(o.path("id").asString(),
                        o.path("text").asString(), o.path("found").asBoolean())));
                out.add(place(st.path("number").asString(), number, st.path("title").asString(),
                        st.path("found").asBoolean(), List.copyOf(outcomes), byExternal, taken,
                        chapterNode == null ? List.of() : tree.nodes().stream()
                                .filter(n -> chapterNode.equals(n.parentId())).toList()));
            }
        }
        return out;
    }

    private static PreviewItem place(String number, String parent, String title, boolean found, List<Outcome> outcomes,
                                     Map<String, ContentAdmin.TreeNode> byExternal, Set<UUID> taken,
                                     List<ContentAdmin.TreeNode> siblings) {
        ContentAdmin.TreeNode existing = byExternal.get(number);
        if (existing != null) {
            taken.add(existing.id());
            return new PreviewItem(number, parent, title, found, outcomes, "EXISTS", existing.id(), existing.title());
        }
        String want = SyllabusText.squash(title);
        for (ContentAdmin.TreeNode n : siblings) {
            if (n.externalId() != null || taken.contains(n.id())) {
                continue;
            }
            String own = n.title().strip();
            boolean sameNumber = own.matches(java.util.regex.Pattern.quote(number) + "\\.?\\s.*");
            String ownTitle = own.replaceFirst("^[0-9A-Za-z]+(\\.[0-9A-Za-z]+)*\\.?\\s+", "");
            if (sameNumber || SyllabusText.squash(ownTitle).equals(want) || SyllabusText.squash(own).equals(want)) {
                taken.add(n.id());
                return new PreviewItem(number, parent, title, found, outcomes, "MATCH", n.id(), n.title());
            }
        }
        return new PreviewItem(number, parent, title, found, outcomes, "NEW", null, null);
    }

    private static String levelName(ContentAdmin.Tree tree, int depth) {
        return tree.levels().stream().filter(l -> l.depth() == depth).map(ContentAdmin.TreeLevel::name).findFirst()
                .orElse("");
    }

    private Run succeeded(UUID runId) {
        Run run = get(runId);
        if (!"SUCCEEDED".equals(run.status())) {
            throw new ApiException(ProblemCode.CONFLICT, "This run has no outline to add.");
        }
        return run;
    }

    static final String SELECT = """
            SELECT r.*, p.name AS prompt_name, v.number AS prompt_version
              FROM syllabus_tree_run r
              JOIN prompt p ON p.id = r.prompt_id
              JOIN prompt_version v ON v.id = r.prompt_version_id""";

    private Run row(ResultSet rs, int i) throws SQLException {
        return new Run(rs.getObject("id", UUID.class), rs.getObject("category_id", UUID.class),
                rs.getObject("parent_node_id", UUID.class), rs.getObject("material_id", UUID.class),
                rs.getString("material_title"), rs.getInt("version_no"), (Integer) rs.getObject("page_from"),
                (Integer) rs.getObject("page_to"), rs.getString("instructions"), rs.getString("prompt_name"),
                rs.getInt("prompt_version"), rs.getString("status"),
                rs.getString("output") == null ? null : json.readTree(rs.getString("output")),
                json.readTree(rs.getString("validation")), (Integer) rs.getObject("tokens_in"),
                (Integer) rs.getObject("tokens_out"), rs.getBigDecimal("cost_usd"), rs.getString("model"),
                rs.getString("error"), rs.getObject("created_at", OffsetDateTime.class),
                rs.getObject("finished_at", OffsetDateTime.class), rs.getObject("applied_at", OffsetDateTime.class));
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
