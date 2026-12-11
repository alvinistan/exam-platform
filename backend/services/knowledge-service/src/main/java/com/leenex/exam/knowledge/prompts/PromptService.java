package com.leenex.exam.knowledge.prompts;

import com.leenex.exam.knowledge.packages.ContentAdmin;
import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import com.leenex.exam.platform.web.UuidV7;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The prompt store (ADR-022 §4, DESIGN §5.2). Each learning section has a collection of prompts, one per key; for a
 * request the most specific enabled prompt of each key wins. Versions are immutable and rollback points the prompt at
 * an older one. A CATEGORY-or-narrower prompt only ever applies inside its own category.
 */
@Service
public class PromptService {

    /** The section key of the prompt that turns a syllabus into chapters and subtopics (not a lesson section). */
    public static final String TREE_SECTION = "syllabus-tree";

    private static final Logger log = LoggerFactory.getLogger(PromptService.class);

    /** Least to most specific. */
    public static final List<String> SCOPES = List.of("GLOBAL", "CATEGORY", "CURRICULUM", "QUALIFICATION", "SUBJECT",
            "CHAPTER", "SUBTOPIC");
    public static final Set<String> QUALIFICATIONS = Set.of("AS", "A_LEVEL");
    private static final Set<String> FORMATS = Set.of("LESSON_BLOCKS", "JSON");
    private static final Set<String> KNOWLEDGE_SCOPES = Set.of("TARGET_SUBTOPIC", "WITHIN_CHAPTER", "CROSS_CHAPTER",
            "SYLLABUS_SYNTHESIS");

    public record VersionInput(String systemInstruction, String userTemplate, String outputFormat, JsonNode outputSchema,
                               UUID modelId, BigDecimal temperature, Integer maxOutputTokens, Integer maxOutputChars,
                               String knowledgeScope, String qualificationFilter, String note) {
    }

    public record PromptInput(String sectionKey, String key, String name, String description, String scopeLevel,
                              UUID categoryId, String scopeRef, Boolean enabled, VersionInput version) {
    }

    /**
     * @param ready false while the current version has no system instruction (an import waiting for its framework);
     *              such a prompt can't be turned on
     */
    public record Summary(UUID id, String sectionKey, String key, String name, String description, String scopeLevel,
                          UUID categoryId, String scopeRef, boolean enabled, String status, String source,
                          String sourcePackageCode, UUID currentVersionId, int currentVersion, int versions, int briefs,
                          UUID copiedFromId, boolean ready, int version, OffsetDateTime updatedAt) {
    }

    public record Version(UUID id, int number, String systemInstruction, String userTemplate, List<String> variables,
                          String outputFormat, JsonNode outputSchema, UUID modelId, BigDecimal temperature,
                          Integer maxOutputTokens, Integer maxOutputChars, String knowledgeScope,
                          String qualificationFilter, String note, UUID createdBy, OffsetDateTime createdAt) {
    }

    public record VersionHeader(UUID id, int number, String note, UUID createdBy, OffsetDateTime createdAt,
                                boolean current) {
    }

    public record Detail(Summary prompt, Version current, List<VersionHeader> versions) {
    }

    public record Brief(String nodeExternalId, String text, OffsetDateTime updatedAt) {
    }

    /** One prompt key of a section as a request sees it: the prompt that applies, then the others that match. */
    public record Resolved(String key, Summary chosen, List<Summary> overridden) {
    }

    public record Resolution(UUID categoryId, String sectionKey, UUID nodeId, String qualification,
                             List<Resolved> prompts) {
    }

    public record Preview(UUID promptId, int versionNumber, String system, String user, Map<String, String> values,
                          List<String> filledAtGeneration) {
    }

    private final JdbcClient jdbc;
    private final ContentAdmin content;
    private final JsonMapper json;

    public PromptService(JdbcClient jdbc, ContentAdmin content, JsonMapper json) {
        this.jdbc = jdbc;
        this.content = content;
        this.json = json;
    }

    // ---- reading

    /** A category's prompts and the global ones, optionally for one section. Archived ones only when asked. */
    public List<Summary> list(UUID categoryId, String sectionKey, boolean archived) {
        return jdbc.sql(SELECT + """
                         WHERE (p.category_id = :c OR p.category_id IS NULL)
                           AND (CAST(:s AS text) IS NULL OR p.section_key = :s)
                           AND (:archived OR p.status = 'ACTIVE')
                         ORDER BY p.section_key, p.key, """ + RANK + ", p.created_at")
                .param("c", categoryId).param("s", sectionKey).param("archived", archived)
                .query(PromptService::summaryRow).list();
    }

    public Detail detail(UUID promptId) {
        Summary s = summary(promptId);
        List<VersionHeader> versions = jdbc.sql("""
                        SELECT id, number, note, created_by, created_at FROM prompt_version
                         WHERE prompt_id = :p ORDER BY number DESC""")
                .param("p", promptId)
                .query((rs, i) -> new VersionHeader(rs.getObject("id", UUID.class), rs.getInt("number"),
                        rs.getString("note"), rs.getObject("created_by", UUID.class),
                        rs.getObject("created_at", OffsetDateTime.class),
                        rs.getObject("id", UUID.class).equals(s.currentVersionId())))
                .list();
        return new Detail(s, version(promptId, s.currentVersionId()), versions);
    }

    public Version version(UUID promptId, UUID versionId) {
        return jdbc.sql("SELECT * FROM prompt_version WHERE id = :v AND prompt_id = :p").param("v", versionId)
                .param("p", promptId).query(this::versionRow).optional()
                .orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "Version not found."));
    }

    // ---- changing

    @Transactional
    public Detail create(PromptInput in, String bearer, UUID actor) {
        String section = slug(in.sectionKey(), 40, "section key");
        String key = slug(in.key(), 60, "prompt key");
        String scope = scope(in.scopeLevel());
        UUID categoryId = "GLOBAL".equals(scope) ? null : required(in.categoryId(), "Choose the category.");
        String ref = checkScope(scope, categoryId, in.scopeRef(), section, bearer);
        if (exists(section, key, scope, categoryId, ref)) {
            throw new ApiException(ProblemCode.CONFLICT, "A prompt “" + key + "” already exists at this scope for this"
                    + " section. Add a version to it instead.");
        }
        VersionInput v = checkVersion(required(in.version(), "Add the prompt text."));
        boolean enabled = in.enabled() == null || in.enabled();
        if (enabled && v.systemInstruction() == null) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "Add the system instruction before turning the prompt"
                    + " on.");
        }
        UUID id = UuidV7.generate();
        jdbc.sql("""
                INSERT INTO prompt (id, section_key, key, name, description, scope_level, category_id, scope_ref, enabled,
                                    created_by, updated_by)
                VALUES (:id, :section, :key, :name, :description, :scope, :c, :ref, :enabled, :actor, :actor)""")
                .param("id", id).param("section", section).param("key", key).param("name", name(in.name()))
                .param("description", description(in.description())).param("scope", scope).param("c", categoryId)
                .param("ref", ref).param("enabled", enabled).param("actor", actor).update();
        insertVersion(id, v, actor);
        log.info("Prompt {} ({}/{} at {}) created by {}", id, section, key, scope, actor);
        return detail(id);
    }

    /** Name, description and on/off. */
    @Transactional
    public Detail update(UUID promptId, String name, String description, Boolean enabled, Integer version, UUID actor) {
        Summary s = locked(promptId);
        if (version == null || version != s.version()) {
            throw new ApiException(ProblemCode.CONFLICT, "Someone else changed this prompt. Reload to see their changes.");
        }
        boolean on = enabled == null ? s.enabled() : enabled;
        if (on && !"ACTIVE".equals(s.status())) {
            throw new ApiException(ProblemCode.CONFLICT, "Restore the prompt before turning it on.");
        }
        if (on && !s.ready()) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "Add a version with a system instruction before turning"
                    + " the prompt on.");
        }
        jdbc.sql("""
                UPDATE prompt SET name = :name, description = :description, enabled = :enabled, updated_by = :actor,
                       updated_at = now(), version = version + 1 WHERE id = :id""")
                .param("id", promptId).param("name", name(name)).param("description", description(description))
                .param("enabled", on).param("actor", actor).update();
        return detail(promptId);
    }

    /** Saves a new immutable version and makes it the current one. */
    @Transactional
    public Detail addVersion(UUID promptId, VersionInput in, UUID actor) {
        locked(promptId);
        insertVersion(promptId, checkVersion(in), actor);
        touch(promptId, actor);
        return detail(promptId);
    }

    /** Points the prompt at an older (or any) version of its own. */
    @Transactional
    public Detail rollback(UUID promptId, UUID versionId, UUID actor) {
        Summary s = locked(promptId);
        Version v = version(promptId, versionId);
        if (s.enabled() && v.systemInstruction() == null) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "That version has no system instruction; turn the"
                    + " prompt off first.");
        }
        jdbc.sql("UPDATE prompt SET current_version_id = :v WHERE id = :id").param("v", versionId)
                .param("id", promptId).update();
        touch(promptId, actor);
        return detail(promptId);
    }

    @Transactional
    public Detail archive(UUID promptId, boolean archived, UUID actor) {
        locked(promptId);
        jdbc.sql("UPDATE prompt SET status = :status, enabled = CASE WHEN :archived THEN false ELSE enabled END"
                        + " WHERE id = :id")
                .param("status", archived ? "ARCHIVED" : "ACTIVE").param("archived", archived).param("id", promptId)
                .update();
        touch(promptId, actor);
        return detail(promptId);
    }

    /**
     * Safe deletion: only a prompt no lesson generation request used (Learning Phase 8). Lesson versions refer to
     * prompts only through those requests. A prompt that has been used is archived instead.
     */
    @Transactional
    public void delete(UUID promptId, UUID actor) {
        Summary s = locked(promptId);
        int references = references(promptId);
        if (references > 0) {
            throw new ApiException(ProblemCode.CONFLICT, "“" + s.name() + "” has been used, so it can't be deleted."
                    + " Archive it instead.");
        }
        jdbc.sql("UPDATE prompt SET current_version_id = NULL WHERE id = :id").param("id", promptId).update();
        jdbc.sql("DELETE FROM prompt WHERE id = :id").param("id", promptId).update();
        log.info("Prompt {} ({}/{}) deleted by {}", promptId, s.sectionKey(), s.key(), actor);
    }

    /** How many lesson generation requests used the prompt. */
    int references(UUID promptId) {
        return jdbc.sql("SELECT count(*) FROM lesson_generation_request WHERE prompt_id = :p").param("p", promptId)
                .query(Integer.class).single();
    }

    /**
     * "Customise": copies the prompt's current version (and its briefs) to a narrower scope, as a new prompt with the
     * same section and key. The original isn't changed.
     */
    @Transactional
    public Detail copy(UUID promptId, String scopeLevel, UUID categoryId, String scopeRef, String bearer, UUID actor) {
        Summary s = summary(promptId);
        String scope = scope(scopeLevel);
        if (SCOPES.indexOf(scope) <= SCOPES.indexOf(s.scopeLevel())) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "Copy to a narrower scope than "
                    + s.scopeLevel().toLowerCase() + ".");
        }
        UUID category = s.categoryId() != null ? s.categoryId() : required(categoryId, "Choose the category.");
        if (s.categoryId() != null && categoryId != null && !categoryId.equals(s.categoryId())) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "A category's prompt can only be customised inside that"
                    + " category.");
        }
        String ref = checkScope(scope, category, scopeRef, s.sectionKey(), bearer);
        if (exists(s.sectionKey(), s.key(), scope, category, ref)) {
            throw new ApiException(ProblemCode.CONFLICT, "This scope already has its own “" + s.key() + "” prompt.");
        }
        Version v = version(promptId, s.currentVersionId());
        UUID id = UuidV7.generate();
        jdbc.sql("""
                INSERT INTO prompt (id, section_key, key, name, description, scope_level, category_id, scope_ref, enabled,
                                    copied_from_id, created_by, updated_by)
                VALUES (:id, :section, :key, :name, :description, :scope, :c, :ref, :enabled, :from, :actor, :actor)""")
                .param("id", id).param("section", s.sectionKey()).param("key", s.key()).param("name", s.name())
                .param("description", s.description()).param("scope", scope).param("c", category).param("ref", ref)
                .param("enabled", s.ready() && s.enabled()).param("from", promptId).param("actor", actor).update();
        insertVersion(id, new VersionInput(v.systemInstruction(), v.userTemplate(), v.outputFormat(), v.outputSchema(),
                v.modelId(), v.temperature(), v.maxOutputTokens(), v.maxOutputChars(), v.knowledgeScope(),
                v.qualificationFilter(), "Copied from version " + v.number() + " of the "
                + s.scopeLevel().toLowerCase() + " prompt"), actor);
        jdbc.sql("""
                INSERT INTO prompt_brief (prompt_id, node_external_id, text, updated_by)
                SELECT :id, node_external_id, text, :actor FROM prompt_brief WHERE prompt_id = :from""")
                .param("id", id).param("actor", actor).param("from", promptId).update();
        return detail(id);
    }

    // ---- briefs

    public List<Brief> briefs(UUID promptId) {
        summary(promptId);
        return jdbc.sql("SELECT node_external_id, text, updated_at FROM prompt_brief WHERE prompt_id = :p"
                        + " ORDER BY node_external_id")
                .param("p", promptId)
                .query((rs, i) -> new Brief(rs.getString(1), rs.getString(2), rs.getObject(3, OffsetDateTime.class)))
                .list();
    }

    @Transactional
    public Brief saveBrief(UUID promptId, String externalId, String text, UUID actor) {
        locked(promptId);
        if (externalId == null || !externalId.matches("[A-Za-z0-9][A-Za-z0-9._-]{0,59}")) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "A brief is for one canonical id, such as C01-S02.");
        }
        if (text == null || text.isBlank() || text.length() > 20000) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "A brief has 1 to 20,000 characters.");
        }
        if (!PromptVariables.used(text).isEmpty()) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "A brief is plain text; it can't use {{variables}}.");
        }
        jdbc.sql("""
                INSERT INTO prompt_brief (prompt_id, node_external_id, text, updated_by) VALUES (:p, :e, :t, :a)
                ON CONFLICT (prompt_id, node_external_id) DO UPDATE
                   SET text = EXCLUDED.text, updated_by = EXCLUDED.updated_by, updated_at = now()""")
                .param("p", promptId).param("e", externalId).param("t", text.strip()).param("a", actor).update();
        touch(promptId, actor);
        return briefs(promptId).stream().filter(b -> b.nodeExternalId().equals(externalId)).findFirst().orElseThrow();
    }

    @Transactional
    public void deleteBrief(UUID promptId, String externalId, UUID actor) {
        locked(promptId);
        int removed = jdbc.sql("DELETE FROM prompt_brief WHERE prompt_id = :p AND node_external_id = :e")
                .param("p", promptId).param("e", externalId).update();
        if (removed == 0) {
            throw new ApiException(ProblemCode.NOT_FOUND, "Brief not found.");
        }
        touch(promptId, actor);
    }

    // ---- resolution

    /**
     * For a section of a category (and optionally one tree item and a qualification), which prompt of each key
     * applies. Only enabled, active prompts whose scope matches take part; the most specific wins, and among SUBJECT
     * prompts the nearest item above wins. Turned-off prompts that match are listed as overridden too, so the screen
     * can say why they don't apply.
     */
    public Resolution resolve(UUID categoryId, String sectionKey, UUID nodeId, String qualification, String bearer) {
        String section = slug(sectionKey, 40, "section key");
        if (qualification != null && !QUALIFICATIONS.contains(qualification)) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "Qualification is AS or A_LEVEL.");
        }
        Map<String, Integer> nodeRank = new LinkedHashMap<>(); // node id → how near (0 = the item itself)
        Map<String, String> nodeScope = new LinkedHashMap<>(); // node id → SUBTOPIC / CHAPTER / SUBJECT
        if (nodeId != null) {
            ContentAdmin.Tree tree = content.tree(bearer, categoryId);
            List<ContentAdmin.TreeNode> chain = tree.chain(nodeId);
            if (chain.isEmpty()) {
                throw new ApiException(ProblemCode.NOT_FOUND, "That item isn't in this category.");
            }
            int chapterDepth = tree.chapterDepth();
            for (int i = 0; i < chain.size(); i++) {
                ContentAdmin.TreeNode n = chain.get(i);
                String level = n.depth() == tree.deepest() && i == 0 ? "SUBTOPIC"
                        : n.depth() == chapterDepth ? "CHAPTER" : n.depth() < chapterDepth ? "SUBJECT" : null;
                if (level != null) {
                    nodeRank.put(n.id().toString(), i);
                    nodeScope.put(n.id().toString(), level);
                }
            }
        }
        List<String> packageCodes = jdbc.sql("SELECT code FROM knowledge_package WHERE category_id = :c"
                        + " AND status = 'ACTIVE'")
                .param("c", categoryId).query(String.class).list();
        List<Summary> candidates = jdbc.sql(SELECT + """
                         WHERE p.section_key = :s AND p.status = 'ACTIVE'
                           AND (p.category_id = :c OR p.category_id IS NULL)""")
                .param("s", section).param("c", categoryId).query(PromptService::summaryRow).list().stream()
                .filter(p -> switch (p.scopeLevel()) {
                    case "GLOBAL", "CATEGORY" -> true;
                    case "CURRICULUM" -> packageCodes.contains(p.scopeRef());
                    case "QUALIFICATION" -> p.scopeRef().equals(qualification);
                    default -> p.scopeLevel().equals(nodeScope.get(p.scopeRef()));
                })
                .sorted(Comparator.comparingInt((Summary p) -> -SCOPES.indexOf(p.scopeLevel()))
                        .thenComparingInt(p -> nodeRank.getOrDefault(String.valueOf(p.scopeRef()), 0)))
                .toList();
        Map<String, List<Summary>> byKey = new LinkedHashMap<>();
        candidates.stream().sorted(Comparator.comparing(Summary::key)).map(Summary::key).distinct()
                .forEach(k -> byKey.put(k, new ArrayList<>()));
        candidates.forEach(p -> byKey.get(p.key()).add(p));
        List<Resolved> resolved = new ArrayList<>();
        byKey.forEach((k, list) -> {
            Summary chosen = list.stream().filter(Summary::enabled).findFirst().orElse(null);
            resolved.add(new Resolved(k, chosen, list.stream().filter(p -> p != chosen).toList()));
        });
        return new Resolution(categoryId, section, nodeId, qualification, resolved);
    }

    // ---- preview

    /**
     * Renders a version for one subtopic with what is known now. The evidence (and the topic, when none is named) is
     * added only when a lesson is generated, so it shows as a placeholder.
     */
    public Preview preview(UUID promptId, UUID versionId, UUID categoryId, UUID nodeId, String qualification,
                           String bearer) {
        Summary s = summary(promptId);
        Version v = version(promptId, versionId == null ? s.currentVersionId() : versionId);
        UUID category = s.categoryId() != null ? s.categoryId() : required(categoryId, "Choose the category.");
        if (categoryId != null && !categoryId.equals(category)) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "This prompt belongs to another category.");
        }
        if (qualification != null && !QUALIFICATIONS.contains(qualification)) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "Qualification is AS or A_LEVEL.");
        }
        Map<String, String> values = values(promptId, category, s.sectionKey(), required(nodeId, "Choose a subtopic."),
                qualification, bearer);
        values.put("evidence", "[The approved knowledge for " + (values.get("subtopic_id").isEmpty()
                ? values.get("subtopic_title") : values.get("subtopic_id")) + " is added here when a lesson is"
                + " generated: at most 12 records, quoted in <evidence> blocks.]");
        values.put("topic_title", "");
        values.put("topic_description", "");
        return new Preview(promptId, v.number(), PromptVariables.render(v.systemInstruction(), values),
                PromptVariables.render(v.userTemplate(), values), values,
                List.of("evidence", "topic_title", "topic_description"));
    }

    /**
     * The variables known before generation for a subtopic: titles and ids from the lesson tree, the section's name,
     * the qualification, the prompt's brief for the subtopic, its objectives (from the category's active package) and
     * the level limits. Generation adds the evidence and the topic (Learning Phase 8).
     */
    public Map<String, String> values(UUID promptId, UUID category, String sectionKey, UUID nodeId, String qualification,
                                      String bearer) {
        ContentAdmin.Tree tree = content.tree(bearer, category);
        List<ContentAdmin.TreeNode> chain = tree.chain(nodeId);
        if (chain.isEmpty() || chain.getFirst().depth() != tree.deepest()) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "Preview with an item on the deepest level.");
        }
        ContentAdmin.TreeNode subtopic = chain.getFirst();
        int chapterDepth = tree.chapterDepth();
        Optional<ContentAdmin.TreeNode> chapter = chain.stream().filter(n -> n.depth() == chapterDepth).findFirst();
        Optional<ContentAdmin.TreeNode> subject = chain.stream().filter(n -> n.depth() == chapterDepth - 1).findFirst();
        String sectionName = content.sections(bearer, category).stream().filter(x -> x.key().equals(sectionKey))
                .map(ContentAdmin.Section::name).findFirst().orElse(sectionKey);
        Map<String, String> values = new LinkedHashMap<>();
        values.put("subject_title", subject.map(ContentAdmin.TreeNode::title).orElse(""));
        values.put("chapter_id", chapter.map(ContentAdmin.TreeNode::externalId).map(Objects::toString).orElse(""));
        values.put("chapter_title", chapter.map(ContentAdmin.TreeNode::title).orElse(""));
        values.put("subtopic_id", subtopic.externalId() == null ? "" : subtopic.externalId());
        values.put("subtopic_title", subtopic.title());
        values.put("section_name", sectionName);
        values.put("qualification", qualification == null ? "" : "AS".equals(qualification) ? "AS" : "A Level");
        values.put("brief", subtopic.externalId() == null ? "" : jdbc.sql("""
                        SELECT text FROM prompt_brief WHERE prompt_id = :p AND node_external_id = :e""")
                .param("p", promptId).param("e", subtopic.externalId()).query(String.class).optional().orElse(""));
        String objectives = subtopic.externalId() == null ? "" : String.join(", ", jdbc.sql("""
                        SELECT DISTINCT o.objective_id FROM knowledge_unit_objective o
                          JOIN knowledge_unit u ON u.package_id = o.package_id AND u.knowledge_id = o.knowledge_id
                          JOIN knowledge_package k ON k.id = u.package_id
                         WHERE k.category_id = :c AND k.status = 'ACTIVE' AND u.subtopic_id = :e
                         ORDER BY 1""")
                .param("c", category).param("e", subtopic.externalId()).query(String.class).list());
        if (objectives.isEmpty() && subtopic.externalId() != null) {
            // no package: the learning outcomes taken from the syllabus, each with its id
            objectives = String.join("\n", jdbc.sql("""
                            SELECT outcome_id || ' ' || text FROM lesson_outcome
                             WHERE category_id = :c AND subtopic_external_id = :e ORDER BY position""")
                    .param("c", category).param("e", subtopic.externalId()).query(String.class).list());
        }
        values.put("objectives", objectives);
        values.put("level_limits", qualification == null ? "" : "AS".equals(qualification)
                ? "AS only: leave out anything marked A Level." : "AS and A Level content.");
        return values;
    }

    // ---- used by the package import

    Optional<Summary> find(String section, String key, String scope, UUID categoryId, String ref) {
        return jdbc.sql(SELECT + """
                         WHERE p.section_key = :s AND p.key = :k AND p.scope_level = :scope
                           AND p.category_id IS NOT DISTINCT FROM :c AND p.scope_ref IS NOT DISTINCT FROM :ref""")
                .param("s", section).param("k", key).param("scope", scope).param("c", categoryId).param("ref", ref)
                .query(PromptService::summaryRow).optional();
    }

    /** Inserts an imported prompt with its first version. */
    UUID insertImported(String section, String key, String name, String description, String scope, UUID categoryId,
                        String ref, boolean enabled, String packageCode, VersionInput v, UUID actor) {
        VersionInput checked = checkVersion(v);
        UUID id = UuidV7.generate();
        jdbc.sql("""
                INSERT INTO prompt (id, section_key, key, name, description, scope_level, category_id, scope_ref, enabled,
                                    source, source_package_code, created_by, updated_by)
                VALUES (:id, :section, :key, :name, :description, :scope, :c, :ref, :enabled, 'PACKAGE', :code, :actor,
                        :actor)""")
                .param("id", id).param("section", section).param("key", key).param("name", name)
                .param("description", description).param("scope", scope).param("c", categoryId).param("ref", ref)
                .param("enabled", enabled).param("code", packageCode).param("actor", actor).update();
        insertVersion(id, checked, actor);
        return id;
    }

    /** Adds a version unless the current one already has these texts; true when one was added. */
    boolean addVersionIfChanged(UUID promptId, VersionInput v, UUID actor) {
        Summary s = locked(promptId);
        Version current = version(promptId, s.currentVersionId());
        if (Objects.equals(current.systemInstruction(), v.systemInstruction())
                && current.userTemplate().equals(v.userTemplate())) {
            return false;
        }
        insertVersion(promptId, checkVersion(v), actor);
        touch(promptId, actor);
        return true;
    }

    // ---- helpers

    private void insertVersion(UUID promptId, VersionInput v, UUID actor) {
        int number = jdbc.sql("SELECT coalesce(max(number), 0) + 1 FROM prompt_version WHERE prompt_id = :p")
                .param("p", promptId).query(Integer.class).single();
        UUID id = UuidV7.generate();
        jdbc.sql("""
                INSERT INTO prompt_version (id, prompt_id, number, system_instruction, user_template, variables,
                    output_format, output_schema, model_id, temperature, max_output_tokens, max_output_chars,
                    knowledge_scope, qualification_filter, note, created_by)
                VALUES (:id, :p, :n, :system, :user, :vars, :format, CAST(:schema AS jsonb), :model, :temperature,
                    :tokens, :chars, :scope, :qualification, :note, :actor)""")
                .param("id", id).param("p", promptId).param("n", number).param("system", v.systemInstruction())
                .param("user", v.userTemplate())
                .param("vars", PromptVariables.used(v.systemInstruction(), v.userTemplate()).toArray(String[]::new))
                .param("format", v.outputFormat())
                .param("schema", v.outputSchema() == null ? null : json.writeValueAsString(v.outputSchema()))
                .param("model", v.modelId()).param("temperature", v.temperature()).param("tokens", v.maxOutputTokens())
                .param("chars", v.maxOutputChars()).param("scope", v.knowledgeScope())
                .param("qualification", v.qualificationFilter()).param("note", v.note()).param("actor", actor)
                .update();
        jdbc.sql("UPDATE prompt SET current_version_id = :v WHERE id = :p").param("v", id).param("p", promptId).update();
    }

    /** Checks a version's settings and fills the defaults. */
    private VersionInput checkVersion(VersionInput v) {
        String system = blankToNull(v.systemInstruction());
        String user = blankToNull(v.userTemplate());
        if (user == null) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "Add the user template.");
        }
        if (user.length() > 50000 || (system != null && system.length() > 50000)) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "A prompt text has at most 50,000 characters.");
        }
        List<String> unknown = PromptVariables.unknown(system, user);
        if (!unknown.isEmpty()) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "Unknown variable" + (unknown.size() == 1 ? " " : "s ")
                    + String.join(", ", unknown.stream().map(n -> "{{" + n + "}}").toList())
                    + ". Use only the listed variables.");
        }
        String format = v.outputFormat() == null ? "LESSON_BLOCKS" : v.outputFormat();
        if (!FORMATS.contains(format)) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "Output format is LESSON_BLOCKS or JSON.");
        }
        JsonNode schema = v.outputSchema() == null || v.outputSchema().isNull() ? null : v.outputSchema();
        if ("JSON".equals(format)) {
            checkSchema(schema);
        } else if (schema != null) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "Lesson blocks use the fixed block contract; leave the"
                    + " schema empty.");
        }
        if (v.modelId() != null && jdbc.sql("SELECT count(*) FROM ai_model WHERE id = :m AND for_text AND enabled")
                .param("m", v.modelId()).query(Integer.class).single() == 0) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "Choose an enabled text model, or leave it empty to use"
                    + " the category's.");
        }
        if (v.temperature() != null && (v.temperature().signum() < 0 || v.temperature().compareTo(BigDecimal.TWO) > 0)) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "Temperature is from 0 to 2.");
        }
        if (v.maxOutputTokens() != null && (v.maxOutputTokens() < 256 || v.maxOutputTokens() > 32000)) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "Maximum output tokens is from 256 to 32,000.");
        }
        if (v.maxOutputChars() != null && (v.maxOutputChars() < 1000 || v.maxOutputChars() > 200000)) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "Maximum output characters is from 1,000 to 200,000.");
        }
        String knowledge = v.knowledgeScope() == null ? "TARGET_SUBTOPIC" : v.knowledgeScope();
        if (!KNOWLEDGE_SCOPES.contains(knowledge)) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "Unknown knowledge scope.");
        }
        String qualification = blankToNull(v.qualificationFilter());
        if (qualification != null && !QUALIFICATIONS.contains(qualification)) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "Qualification filter is AS, A_LEVEL or empty.");
        }
        String note = blankToNull(v.note());
        if (note != null && note.length() > 1000) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "A note has at most 1,000 characters.");
        }
        return new VersionInput(system, user, format, schema, v.modelId(), v.temperature(), v.maxOutputTokens(),
                v.maxOutputChars(), knowledge, qualification, note);
    }

    /** A JSON output schema must be a valid, self-contained JSON Schema (no outside references). */
    private static void checkSchema(JsonNode schema) {
        if (schema == null || !schema.isObject()) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "A JSON prompt needs an output schema (a JSON object).");
        }
        if (schema.toString().length() > 50000) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "The schema is too long (at most 50,000 characters).");
        }
        List<String> refs = schema.findValuesAsString("$ref");
        if (refs.stream().anyMatch(r -> !r.startsWith("#"))) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "The schema may only refer to its own parts ($ref"
                    + " starting with #).");
        }
        try {
            SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12).getSchema(schema)
                    .validate(JsonMapper.builder().build().readTree("{}"));
        } catch (RuntimeException e) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "The output schema isn't valid JSON Schema: "
                    + e.getMessage());
        }
    }

    /**
     * Checks the scope's reference and that the section belongs to the category, and returns the reference to store.
     */
    private String checkScope(String scope, UUID categoryId, String scopeRef, String section, String bearer) {
        String ref = blankToNull(scopeRef);
        if ("GLOBAL".equals(scope) || "CATEGORY".equals(scope)) {
            if (ref != null) {
                throw new ApiException(ProblemCode.VALIDATION_FAILED, "A " + scope.toLowerCase() + " prompt has no"
                        + " scope reference.");
            }
        }
        if ("GLOBAL".equals(scope)) {
            return null;
        }
        if (TREE_SECTION.equals(section)) {
            // the syllabus prompt isn't a lesson section; it applies to a whole category or everywhere
            if (!"CATEGORY".equals(scope)) {
                throw new ApiException(ProblemCode.VALIDATION_FAILED, "The syllabus prompt can be set for all categories"
                        + " or for one category only.");
            }
            return null;
        }
        if (content.sections(bearer, categoryId).stream().noneMatch(s -> s.key().equals(section))) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "This category has no section “" + section + "”.");
        }
        switch (scope) {
            case "CATEGORY" -> {
                return null;
            }
            case "QUALIFICATION" -> {
                if (ref == null || !QUALIFICATIONS.contains(ref)) {
                    throw new ApiException(ProblemCode.VALIDATION_FAILED, "Choose AS or A_LEVEL.");
                }
                return ref;
            }
            case "CURRICULUM" -> {
                if (ref == null || jdbc.sql("SELECT count(*) FROM knowledge_package WHERE category_id = :c AND code = :r")
                        .param("c", categoryId).param("r", ref).query(Integer.class).single() == 0) {
                    throw new ApiException(ProblemCode.VALIDATION_FAILED, "Choose one of this category's knowledge"
                            + " packages.");
                }
                return ref;
            }
            default -> {
                UUID node;
                try {
                    node = UUID.fromString(required(ref, "Choose the item."));
                } catch (IllegalArgumentException e) {
                    throw new ApiException(ProblemCode.VALIDATION_FAILED, "Choose an item of the lesson tree.");
                }
                ContentAdmin.Tree tree = content.tree(bearer, categoryId);
                ContentAdmin.TreeNode n = tree.node(node).orElseThrow(() -> new ApiException(
                        ProblemCode.VALIDATION_FAILED, "That item isn't in this category's lesson tree."));
                int chapterDepth = tree.chapterDepth();
                boolean fits = switch (scope) {
                    case "SUBTOPIC" -> n.depth() == tree.deepest();
                    case "CHAPTER" -> n.depth() == chapterDepth;
                    default -> n.depth() < chapterDepth;
                };
                if (!fits) {
                    throw new ApiException(ProblemCode.VALIDATION_FAILED, switch (scope) {
                        case "SUBTOPIC" -> "A subtopic prompt belongs to an item on the deepest level.";
                        case "CHAPTER" -> "A chapter prompt belongs to an item on the chapter level.";
                        default -> "A subject prompt belongs to an item above the chapter level.";
                    });
                }
                return node.toString();
            }
        }
    }

    private boolean exists(String section, String key, String scope, UUID categoryId, String ref) {
        return find(section, key, scope, categoryId, ref).isPresent();
    }

    private Summary summary(UUID promptId) {
        return jdbc.sql(SELECT + " WHERE p.id = :id").param("id", promptId).query(PromptService::summaryRow).optional()
                .orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "Prompt not found."));
    }

    private Summary locked(UUID promptId) {
        jdbc.sql("SELECT id FROM prompt WHERE id = :id FOR UPDATE").param("id", promptId).query(UUID.class).optional()
                .orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "Prompt not found."));
        return summary(promptId);
    }

    private void touch(UUID promptId, UUID actor) {
        jdbc.sql("UPDATE prompt SET updated_by = :a, updated_at = now(), version = version + 1 WHERE id = :id")
                .param("a", actor).param("id", promptId).update();
    }

    private static String scope(String scope) {
        if (scope == null || !SCOPES.contains(scope)) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "Scope is one of " + String.join(", ", SCOPES) + ".");
        }
        return scope;
    }

    private static String slug(String value, int max, String what) {
        if (value == null || !value.matches("[a-z0-9]+(-[a-z0-9]+)*") || value.length() > max) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "The " + what + " uses lower-case letters, digits and"
                    + " hyphens (at most " + max + ").");
        }
        return value;
    }

    private static String name(String name) {
        if (name == null || name.isBlank() || name.strip().length() > 120) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "Give the prompt a name of at most 120 characters.");
        }
        return name.strip();
    }

    private static String description(String description) {
        String d = blankToNull(description);
        if (d != null && d.length() > 1000) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "A description has at most 1,000 characters.");
        }
        return d;
    }

    private static <T> T required(T value, String message) {
        if (value == null) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, message);
        }
        return value;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    private static final String RANK = "array_position(ARRAY['GLOBAL','CATEGORY','CURRICULUM','QUALIFICATION','SUBJECT',"
            + "'CHAPTER','SUBTOPIC'], p.scope_level)";

    private static final String SELECT = """
            SELECT p.*, coalesce(v.number, 0) AS current_number, v.system_instruction IS NOT NULL AS ready,
                   (SELECT count(*) FROM prompt_version x WHERE x.prompt_id = p.id) AS versions,
                   (SELECT count(*) FROM prompt_brief b WHERE b.prompt_id = p.id) AS briefs
              FROM prompt p LEFT JOIN prompt_version v ON v.id = p.current_version_id
            """;

    private static Summary summaryRow(ResultSet rs, int i) throws SQLException {
        return new Summary(rs.getObject("id", UUID.class), rs.getString("section_key"), rs.getString("key"),
                rs.getString("name"), rs.getString("description"), rs.getString("scope_level"),
                rs.getObject("category_id", UUID.class), rs.getString("scope_ref"), rs.getBoolean("enabled"),
                rs.getString("status"), rs.getString("source"), rs.getString("source_package_code"),
                rs.getObject("current_version_id", UUID.class), rs.getInt("current_number"), rs.getInt("versions"),
                rs.getInt("briefs"), rs.getObject("copied_from_id", UUID.class), rs.getBoolean("ready"),
                rs.getInt("version"), rs.getObject("updated_at", OffsetDateTime.class));
    }

    private Version versionRow(ResultSet rs, int i) throws SQLException {
        String schema = rs.getString("output_schema");
        java.sql.Array vars = rs.getArray("variables");
        return new Version(rs.getObject("id", UUID.class), rs.getInt("number"), rs.getString("system_instruction"),
                rs.getString("user_template"), Arrays.asList((String[]) vars.getArray()), rs.getString("output_format"),
                schema == null ? null : json.readTree(schema), rs.getObject("model_id", UUID.class),
                rs.getBigDecimal("temperature"), (Integer) rs.getObject("max_output_tokens"),
                (Integer) rs.getObject("max_output_chars"), rs.getString("knowledge_scope"),
                rs.getString("qualification_filter"), rs.getString("note"), rs.getObject("created_by", UUID.class),
                rs.getObject("created_at", OffsetDateTime.class));
    }
}
