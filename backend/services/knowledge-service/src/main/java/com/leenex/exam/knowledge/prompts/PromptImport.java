package com.leenex.exam.knowledge.prompts;

import com.leenex.exam.knowledge.packages.ContentAdmin;
import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Turns a knowledge package's prompt files into prompts (ADR-022 §6), as stored text, word for word:
 * <ul>
 *   <li>the P01 shared prompt becomes one CATEGORY-scope prompt in the Learn section ({@code learn-page}), and its
 *       67 page prompts become that prompt's per-subtopic briefs;</li>
 *   <li>each P02 prompt becomes a SUBTOPIC-scope prompt in the Memory Booster section ({@code memory-booster-page}),
 *       imported <b>off</b> and without a system instruction, because it depends on the P02 master framework v3.0,
 *       which the package doesn't contain (D7).</li>
 * </ul>
 * Importing again adds a version only where the package text changed; a prompt's on/off state is left as the admin set
 * it. All or nothing.
 */
@Service
public class PromptImport {

    static final String LEARN = "learn";
    static final String LEARN_KEY = "learn-page";
    static final String MEMORY = "memory-booster";
    static final String MEMORY_KEY = "memory-booster-page";
    private static final Pattern P02 = Pattern.compile("(?:^|/)(C\\d{2}-S\\d{2})-P02\\.md$");
    private static final Pattern BRIEF = Pattern.compile("^### (C\\d{2}-S\\d{2}) · (.+)$", Pattern.MULTILINE);

    /** The fixed part around the P01 shared prompt: what the generator is given for one subtopic. */
    static final String LEARN_TEMPLATE = """
            Write the Learn page for {{subtopic_id}} · {{subtopic_title}} (chapter {{chapter_id}} · {{chapter_title}}).

            ## Page brief
            {{brief}}

            ## Syllabus objectives
            {{objectives}}

            ## Level
            {{level_limits}}

            ## Approved knowledge
            {{evidence}}""";

    static final String MEMORY_TAIL = """


            ## Approved knowledge
            {{evidence}}""";

    public record Report(String packageCode, String packageVersion, int created, int updated, int unchanged,
                         int briefsCreated, int briefsUpdated, int briefsUnchanged, List<String> skipped) {
    }

    private final JdbcClient jdbc;
    private final PromptService prompts;
    private final ContentAdmin content;

    public PromptImport(JdbcClient jdbc, PromptService prompts, ContentAdmin content) {
        this.jdbc = jdbc;
        this.prompts = prompts;
        this.content = content;
    }

    @Transactional
    public Report importPrompts(UUID packageId, String bearer, UUID actor) {
        record Pkg(UUID categoryId, String code, String version) {
        }
        Pkg pkg = jdbc.sql("SELECT category_id, code, version FROM knowledge_package WHERE id = :id").param("id", packageId)
                .query((rs, i) -> new Pkg(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3))).optional()
                .orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "Package not found."));
        Map<String, String> files = new LinkedHashMap<>();
        jdbc.sql("SELECT path, content FROM package_file WHERE package_id = :id AND role = 'PROMPT' ORDER BY path")
                .param("id", packageId).query((rs, i) -> files.put(rs.getString(1), rs.getString(2))).list();
        if (files.isEmpty()) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "This package has no prompt files.");
        }
        List<String> sectionKeys = content.sections(bearer, pkg.categoryId()).stream().map(ContentAdmin.Section::key)
                .toList();
        ContentAdmin.Tree tree = content.tree(bearer, pkg.categoryId());
        Map<String, UUID> subtopics = new LinkedHashMap<>();
        tree.nodes().stream().filter(n -> n.depth() == tree.deepest() && n.externalId() != null)
                .forEach(n -> subtopics.put(n.externalId(), n.id()));

        int[] counts = new int[6]; // created, updated, unchanged, briefs created, updated, unchanged
        List<String> skipped = new ArrayList<>();
        String note = "Imported from " + pkg.code() + " version " + pkg.version();

        // P01: one prompt for the Learn section, and its page briefs
        Optional<Map.Entry<String, String>> p01 = files.entrySet().stream()
                .filter(e -> e.getKey().endsWith("P01_Chapterwise_67_Creation_Prompts.md")).findFirst();
        if (p01.isPresent()) {
            if (!sectionKeys.contains(LEARN)) {
                skipped.add("P01: this category has no “learn” section.");
            } else {
                String text = p01.get().getValue();
                String shared = between(text, "## Shared prompt", "\n## ");
                if (shared == null) {
                    skipped.add("P01: no “Shared prompt” section found.");
                } else {
                    UUID promptId = upsert(LEARN, LEARN_KEY, "Learn page (P01)",
                            "The package's P01 shared prompt; each subtopic adds its page brief.", "CATEGORY",
                            pkg.categoryId(), null, true, pkg.code(),
                            new PromptService.VersionInput(shared, LEARN_TEMPLATE, "LESSON_BLOCKS", null, null, null, null,
                                    null, "TARGET_SUBTOPIC", null, note), actor, counts);
                    Matcher m = BRIEF.matcher(text);
                    List<int[]> starts = new ArrayList<>();
                    List<String> ids = new ArrayList<>();
                    while (m.find()) {
                        starts.add(new int[] {m.start(), m.end()});
                        ids.add(m.group(1));
                    }
                    for (int i = 0; i < ids.size(); i++) {
                        int from = starts.get(i)[1];
                        int to = i + 1 < starts.size() ? starts.get(i + 1)[0] : text.length();
                        String body = text.substring(from, to);
                        int heading = body.indexOf("\n## ");
                        brief(promptId, ids.get(i), (heading >= 0 ? body.substring(0, heading) : body).strip(), actor,
                                counts);
                    }
                }
            }
        }

        // P02: one prompt per subtopic, off until the P02 framework arrives
        for (Map.Entry<String, String> f : files.entrySet()) {
            Matcher m = P02.matcher(f.getKey());
            if (!m.find()) {
                continue;
            }
            String subtopic = m.group(1);
            if (!sectionKeys.contains(MEMORY)) {
                skipped.add(subtopic + "-P02: this category has no “memory-booster” section.");
                continue;
            }
            UUID node = subtopics.get(subtopic);
            if (node == null) {
                skipped.add(subtopic + "-P02: no subtopic " + subtopic + " in the lesson tree yet (create the chapters"
                        + " and subtopics from the package first).");
                continue;
            }
            upsert(MEMORY, MEMORY_KEY, "Memory Booster for " + subtopic + " (P02)",
                    "Waits for the P02 master framework v3.0, which the package refers to but doesn't contain: add it"
                            + " as the system instruction in a new version, then turn the prompt on.",
                    "SUBTOPIC", pkg.categoryId(), node.toString(), false, pkg.code(),
                    new PromptService.VersionInput(null, f.getValue().strip() + MEMORY_TAIL, "LESSON_BLOCKS", null, null,
                            null, null, null, "TARGET_SUBTOPIC", null, note), actor, counts);
        }
        return new Report(pkg.code(), pkg.version(), counts[0], counts[1], counts[2], counts[3], counts[4], counts[5],
                skipped);
    }

    private UUID upsert(String section, String key, String name, String description, String scope, UUID categoryId,
                        String ref, boolean enabled, String code, PromptService.VersionInput v, UUID actor,
                        int[] counts) {
        Optional<PromptService.Summary> existing = prompts.find(section, key, scope, categoryId, ref);
        if (existing.isEmpty()) {
            counts[0]++;
            return prompts.insertImported(section, key, name, description, scope, categoryId, ref, enabled, code, v,
                    actor);
        }
        if (prompts.addVersionIfChanged(existing.get().id(), v, actor)) {
            counts[1]++;
        } else {
            counts[2]++;
        }
        return existing.get().id();
    }

    private void brief(UUID promptId, String externalId, String text, UUID actor, int[] counts) {
        Optional<String> current = jdbc.sql("SELECT text FROM prompt_brief WHERE prompt_id = :p AND node_external_id = :e")
                .param("p", promptId).param("e", externalId).query(String.class).optional();
        if (current.isPresent() && current.get().equals(text)) {
            counts[5]++;
            return;
        }
        jdbc.sql("""
                INSERT INTO prompt_brief (prompt_id, node_external_id, text, updated_by) VALUES (:p, :e, :t, :a)
                ON CONFLICT (prompt_id, node_external_id) DO UPDATE
                   SET text = EXCLUDED.text, updated_by = EXCLUDED.updated_by, updated_at = now()""")
                .param("p", promptId).param("e", externalId).param("t", text).param("a", actor).update();
        counts[current.isPresent() ? 4 : 3]++;
    }

    /** The text after the heading line up to the next match of {@code end}, or null when the heading is missing. */
    private static String between(String text, String heading, String end) {
        int at = text.indexOf(heading);
        if (at < 0) {
            return null;
        }
        int from = text.indexOf('\n', at);
        int to = text.indexOf(end, from);
        String body = text.substring(from, to < 0 ? text.length() : to).strip();
        return body.isEmpty() ? null : body;
    }
}
