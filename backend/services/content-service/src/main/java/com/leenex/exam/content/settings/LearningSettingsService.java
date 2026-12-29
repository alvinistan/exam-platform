package com.leenex.exam.content.settings;

import com.leenex.exam.content.sections.SectionService;
import com.leenex.exam.content.media.LessonMediaService;
import com.leenex.exam.content.support.AuditLog;
import com.leenex.exam.content.support.CatalogCategories;
import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import com.leenex.exam.platform.web.UuidV7;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Per-category Learning settings and the levels of the category's lesson tree (ADR-021, DESIGN §3.1). Every name is
 * data: a category may use Subject → Chapter → Subtopic, Grade → Unit, or anything else up to six levels.
 */
@Service
public class LearningSettingsService {

    public static final int MAX_LEVELS = 6;

    /**
     * A category's settings with counts the admin screens show.
     *
     * @param inheritingChapters chapters that follow the default page layout, so changing it changes them
     */
    public record Settings(UUID categoryId, boolean enabled, int freeChapterCount, String defaultDisplayMode,
                           boolean defaultAccordionSingleOpen, int version, int levels, int nodes, int publishedNodes,
                           int inheritingChapters) {
    }

    public record SettingsInput(boolean enabled, int freeChapterCount, String defaultDisplayMode,
                                boolean defaultAccordionSingleOpen, Integer version) {
    }

    /** @param inUse true once the tree has nodes: then only names can change */
    public record Levels(UUID categoryId, List<Level> levels, String chapterLevel, boolean inUse) {
    }

    public record LevelInput(String key, String name, String pluralName) {
    }

    public record Usage(UUID categoryId, int nodes, int publishedNodes) {
    }

    private final JdbcClient jdbc;
    private final CatalogCategories catalog;
    private final AuditLog audit;
    private final SectionService sections;
    private final LessonMediaService media;

    public LearningSettingsService(JdbcClient jdbc, CatalogCategories catalog, AuditLog audit, SectionService sections,
                                   LessonMediaService media) {
        this.jdbc = jdbc;
        this.catalog = catalog;
        this.audit = audit;
        this.sections = sections;
        this.media = media;
    }

    public List<Settings> list() {
        return jdbc.sql(SELECT_SETTINGS + " ORDER BY c.created_at").query(LearningSettingsService::settingsRow).list();
    }

    public Optional<Settings> find(UUID categoryId) {
        return jdbc.sql(SELECT_SETTINGS + " WHERE c.category_id = :c").param("c", categoryId)
                .query(LearningSettingsService::settingsRow).optional();
    }

    public Settings get(UUID categoryId) {
        return find(categoryId).orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND,
                "Learning isn't set up for this category yet."));
    }

    /**
     * Creates the category's settings on first save (the category must be active in the exam catalogue) or updates
     * them; {@code version} must match the last read when updating.
     */
    @Transactional
    public Settings save(UUID categoryId, SettingsInput in, UUID actor) {
        Optional<Integer> current = jdbc.sql("SELECT version FROM category_learning WHERE category_id = :c FOR UPDATE")
                .param("c", categoryId).query(Integer.class).optional();
        if (current.isEmpty()) {
            if (!catalog.isActive(categoryId)) {
                throw new ApiException(ProblemCode.NOT_FOUND, "Category not found in the exam catalogue.");
            }
            jdbc.sql("""
                    INSERT INTO category_learning (category_id, enabled, free_chapter_count, default_display_mode,
                                                   default_accordion_single_open, created_by, updated_by)
                    VALUES (:c, :enabled, :free, :mode, :single, :actor, :actor)""")
                    .param("c", categoryId).param("enabled", in.enabled()).param("free", in.freeChapterCount())
                    .param("mode", in.defaultDisplayMode()).param("single", in.defaultAccordionSingleOpen())
                    .param("actor", actor).update();
            // the category starts with its own copy of the default sections (DESIGN §3.3)
            sections.copyTemplates(categoryId);
            audit.record(actor, "LEARNING_SETTINGS_CREATED", "CATEGORY", categoryId, summary(in));
            return get(categoryId);
        }
        if (in.version() == null || !in.version().equals(current.get())) {
            throw new ApiException(ProblemCode.CONFLICT,
                    "Someone else changed these settings. Reload to see their changes.");
        }
        jdbc.sql("""
                UPDATE category_learning
                   SET enabled = :enabled, free_chapter_count = :free, default_display_mode = :mode,
                       default_accordion_single_open = :single, updated_by = :actor, updated_at = now(),
                       version = version + 1
                 WHERE category_id = :c""")
                .param("c", categoryId).param("enabled", in.enabled()).param("free", in.freeChapterCount())
                .param("mode", in.defaultDisplayMode()).param("single", in.defaultAccordionSingleOpen())
                .param("actor", actor).update();
        audit.record(actor, "LEARNING_SETTINGS_SAVED", "CATEGORY", categoryId, summary(in));
        return get(categoryId);
    }

    public Levels levels(UUID categoryId) {
        get(categoryId);
        List<Level> levels = levelsOf(jdbc, categoryId);
        String chapter = levels.stream().filter(Level::holdsDisplaySettings).map(Level::key).findFirst().orElse(null);
        return new Levels(categoryId, levels, chapter, nodeCount(categoryId) > 0);
    }

    /**
     * Replaces the levels. While the tree is empty anything may change; once it has nodes only names may change
     * (same keys, same order, same chapter level), so no existing node ends up at the wrong level.
     */
    @Transactional
    public Levels saveLevels(UUID categoryId, List<LevelInput> input, String chapterLevel, UUID actor) {
        jdbc.sql("SELECT category_id FROM category_learning WHERE category_id = :c FOR UPDATE").param("c", categoryId)
                .query(UUID.class).optional()
                .orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "Learning isn't set up for this category yet."));
        validate(input, chapterLevel);
        List<Level> current = levelsOf(jdbc, categoryId);
        if (nodeCount(categoryId) > 0) {
            String currentChapter = current.stream().filter(Level::holdsDisplaySettings).map(Level::key).findFirst()
                    .orElse(null);
            boolean sameShape = current.size() == input.size() && chapterLevel.equals(currentChapter);
            for (int i = 0; sameShape && i < input.size(); i++) {
                sameShape = current.get(i).key().equals(input.get(i).key());
            }
            if (!sameShape) {
                throw new ApiException(ProblemCode.CONFLICT, "This category already has lessons in its tree, so only"
                        + " the level names can change. Remove the tree's items first to add, remove or reorder levels.");
            }
            for (int i = 0; i < input.size(); i++) {
                jdbc.sql("UPDATE node_type SET name = :n, plural_name = :p, updated_at = now() WHERE id = :id")
                        .param("n", input.get(i).name().strip()).param("p", input.get(i).pluralName().strip())
                        .param("id", current.get(i).id()).update();
            }
        } else {
            // children first: each level points at its parent
            jdbc.sql("DELETE FROM node_type WHERE category_id = :c AND depth > 0").param("c", categoryId).update();
            jdbc.sql("DELETE FROM node_type WHERE category_id = :c").param("c", categoryId).update();
            UUID parent = null;
            for (int i = 0; i < input.size(); i++) {
                LevelInput l = input.get(i);
                UUID id = UuidV7.generate();
                jdbc.sql("""
                        INSERT INTO node_type (id, category_id, depth, parent_type_id, key, name, plural_name,
                                               holds_display_settings, holds_sections)
                        VALUES (:id, :c, :depth, :parent, :key, :name, :plural, :chapter, :sections)""")
                        .param("id", id).param("c", categoryId).param("depth", i).param("parent", parent)
                        .param("key", l.key()).param("name", l.name().strip()).param("plural", l.pluralName().strip())
                        .param("chapter", l.key().equals(chapterLevel)).param("sections", i == input.size() - 1)
                        .update();
                parent = id;
            }
        }
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("levels", input.stream().map(LevelInput::key).toList());
        summary.put("chapterLevel", chapterLevel);
        audit.record(actor, "LEARNING_LEVELS_SAVED", "CATEGORY", categoryId, summary);
        return levels(categoryId);
    }

    public Usage usage(UUID categoryId) {
        record Counts(int nodes, int published) {
        }
        Counts c = jdbc.sql("""
                        SELECT count(*) AS nodes, count(*) FILTER (WHERE state = 'PUBLISHED') AS published
                          FROM learning_node WHERE category_id = :c""")
                .param("c", categoryId)
                .query((rs, i) -> new Counts(rs.getInt("nodes"), rs.getInt("published"))).single();
        return new Usage(categoryId, c.nodes(), c.published());
    }

    /**
     * Removes everything Learning holds for a category; called by catalog-service just before it deletes the
     * category. Refused while any lesson is published. Safe to repeat.
     */
    @Transactional
    public Usage purge(UUID categoryId, UUID actor) {
        boolean exists = jdbc.sql("SELECT category_id FROM category_learning WHERE category_id = :c FOR UPDATE")
                .param("c", categoryId).query(UUID.class).optional().isPresent();
        Usage usage = usage(categoryId);
        if (!exists) {
            return usage;
        }
        if (usage.publishedNodes() > 0) {
            throw new ApiException(ProblemCode.CONFLICT, "This category has published lessons. Unpublish them first.");
        }
        List<String> files = media.keysOf(categoryId);
        // lesson versions that left DRAFT are deleted only with their whole category
        jdbc.sql("SELECT set_config('content.purge', 'on', true)").query(String.class).single();
        jdbc.sql("DELETE FROM category_learning WHERE category_id = :c").param("c", categoryId).update();
        // exams its subtopics linked to (their links went with the subtopics)
        jdbc.sql("DELETE FROM linked_exam WHERE category_id = :c").param("c", categoryId).update();
        media.deleteFilesAfterCommit(files);
        audit.record(actor, "LEARNING_CATEGORY_PURGED", "CATEGORY", categoryId, Map.of("nodes", usage.nodes()));
        return usage;
    }

    /** The category's levels, top first. */
    public static List<Level> levelsOf(JdbcClient jdbc, UUID categoryId) {
        return jdbc.sql("""
                        SELECT id, depth, key, name, plural_name, holds_display_settings, holds_sections,
                               divides_parent
                          FROM node_type WHERE category_id = :c ORDER BY depth""")
                .param("c", categoryId)
                .query((rs, i) -> new Level(rs.getObject("id", UUID.class), rs.getInt("depth"), rs.getString("key"),
                        rs.getString("name"), rs.getString("plural_name"), rs.getBoolean("holds_display_settings"),
                        rs.getBoolean("holds_sections"), rs.getBoolean("divides_parent")))
                .list();
    }

    private int nodeCount(UUID categoryId) {
        return jdbc.sql("SELECT count(*) FROM learning_node WHERE category_id = :c").param("c", categoryId)
                .query(Integer.class).single();
    }

    private static void validate(List<LevelInput> input, String chapterLevel) {
        if (input == null || input.isEmpty() || input.size() > MAX_LEVELS) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "Give between 1 and " + MAX_LEVELS + " levels.");
        }
        Set<String> keys = new HashSet<>();
        for (LevelInput l : input) {
            if (l == null || l.key() == null || !l.key().matches("^[a-z0-9]+(-[a-z0-9]+)*$") || l.key().length() > 40) {
                throw new ApiException(ProblemCode.VALIDATION_FAILED,
                        "Each level needs a short key of lower-case letters, digits and hyphens.");
            }
            if (blankOrLong(l.name()) || blankOrLong(l.pluralName())) {
                throw new ApiException(ProblemCode.VALIDATION_FAILED,
                        "Each level needs a name and a plural name of at most 60 characters.");
            }
            if (!keys.add(l.key())) {
                throw new ApiException(ProblemCode.VALIDATION_FAILED, "Two levels use the key “" + l.key() + "”.");
            }
        }
        if (chapterLevel == null || !keys.contains(chapterLevel)) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED,
                    "Choose which level is the chapter level (where the free rule and the page layout apply).");
        }
    }

    private static boolean blankOrLong(String s) {
        return s == null || s.isBlank() || s.strip().length() > 60;
    }

    private static Map<String, Object> summary(SettingsInput in) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("enabled", in.enabled());
        m.put("freeChapterCount", in.freeChapterCount());
        m.put("defaultDisplayMode", in.defaultDisplayMode());
        m.put("defaultAccordionSingleOpen", in.defaultAccordionSingleOpen());
        return m;
    }

    private static final String SELECT_SETTINGS = """
            SELECT c.category_id, c.enabled, c.free_chapter_count, c.default_display_mode,
                   c.default_accordion_single_open, c.version,
                   (SELECT count(*) FROM node_type t WHERE t.category_id = c.category_id) AS levels,
                   (SELECT count(*) FROM learning_node n WHERE n.category_id = c.category_id) AS nodes,
                   (SELECT count(*) FROM learning_node n WHERE n.category_id = c.category_id
                       AND n.state = 'PUBLISHED') AS published,
                   (SELECT count(*) FROM learning_node n JOIN node_type t ON t.id = n.type_id
                      LEFT JOIN display_setting d ON d.node_id = n.id
                     WHERE n.category_id = c.category_id AND t.holds_display_settings AND d.mode IS NULL)
                       AS inheriting
              FROM category_learning c""";

    private static Settings settingsRow(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
        return new Settings(rs.getObject("category_id", UUID.class), rs.getBoolean("enabled"),
                rs.getInt("free_chapter_count"), rs.getString("default_display_mode"),
                rs.getBoolean("default_accordion_single_open"), rs.getInt("version"), rs.getInt("levels"),
                rs.getInt("nodes"), rs.getInt("published"), rs.getInt("inheriting"));
    }
}
