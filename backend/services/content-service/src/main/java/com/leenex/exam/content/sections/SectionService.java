package com.leenex.exam.content.sections;

import com.leenex.exam.content.support.AuditLog;
import com.leenex.exam.content.support.Slugs;
import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import com.leenex.exam.platform.web.UuidV7;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A category's learning sections and their overrides on tree items (DESIGN §3.3). The sections of an item are
 * resolved from the category's definitions and the overrides on the item and everything above it: for each field the
 * nearest override wins, and a section the category turned off stays off.
 */
@Service
public class SectionService {

    public record Section(UUID id, String key, String name, String description, String iconKey, int position,
                          boolean enabled, boolean studentVisible, List<String> contentTypes, int topics, int version) {
    }

    /**
     * @param missingDefaults keys of the default sections the category doesn't have (deleted, or added since)
     */
    public record CategorySections(UUID categoryId, List<Section> sections, List<String> missingDefaults,
                                   List<SectionCatalog.Option> blockTypes, List<String> icons) {
    }

    public record SectionInput(String key, String name, String description, String iconKey, Boolean enabled,
                               Boolean studentVisible, List<String> contentTypes, Integer version) {
    }

    /** One field set: in an override any of them may be null (inherit). */
    public record Values(Boolean enabled, String name, Integer position) {
    }

    /**
     * A section as one item sees it.
     *
     * @param inherited     what the item gets from the category and the items above it
     * @param inheritedFrom the nearest item above with an override for this section, if any
     * @param own           this item's own override, or null
     * @param effective     what applies here: own over inherited, and off whenever the category turned it off
     */
    public record ItemSection(UUID sectionId, String key, String categoryName, String iconKey, boolean categoryEnabled,
                              boolean studentVisible, Values inherited, String inheritedFrom, Values own,
                              Values effective) {

        public boolean shown() {
            return Boolean.TRUE.equals(effective.enabled());
        }
    }

    public record ItemSections(UUID nodeId, UUID categoryId, String title, int depth, boolean holdsSections,
                               List<ItemSection> sections) {
    }

    public record OverrideInput(UUID sectionId, Boolean enabled, String name, Integer position) {
    }

    private final JdbcClient jdbc;
    private final AuditLog audit;

    public SectionService(JdbcClient jdbc, AuditLog audit) {
        this.jdbc = jdbc;
        this.audit = audit;
    }

    // ---- the category's sections

    public CategorySections list(UUID categoryId) {
        requireSettings(categoryId, false);
        List<Section> sections = sectionsOf(categoryId);
        Set<String> have = new HashSet<>();
        sections.forEach(s -> have.add(s.key()));
        List<String> missing = jdbc.sql("SELECT key FROM section_definition WHERE category_id IS NULL ORDER BY position")
                .query(String.class).list().stream().filter(k -> !have.contains(k)).toList();
        return new CategorySections(categoryId, sections, missing, SectionCatalog.BLOCK_TYPES, SectionCatalog.ICONS);
    }

    @Transactional
    public Section create(UUID categoryId, SectionInput in, UUID actor) {
        requireSettings(categoryId, true);
        int count = jdbc.sql("SELECT count(*) FROM section_definition WHERE category_id = :c").param("c", categoryId)
                .query(Integer.class).single();
        if (count >= SectionCatalog.MAX_SECTIONS) {
            throw new ApiException(ProblemCode.CONFLICT, "A category can have at most " + SectionCatalog.MAX_SECTIONS
                    + " sections.");
        }
        String name = name(in.name());
        String key = blankToNull(in.key());
        if (key == null) {
            key = freeKey(categoryId, Slugs.from(name));
        } else if (!Slugs.valid(key) || key.length() > 40) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED,
                    "A section key uses lower-case letters, digits and hyphens (at most 40).");
        } else if (keyTaken(categoryId, key)) {
            throw new ApiException(ProblemCode.CONFLICT, "Another section already uses the key “" + key + "”.");
        }
        UUID id = UuidV7.generate();
        jdbc.sql("""
                INSERT INTO section_definition (id, category_id, key, name, description, icon_key, position, enabled,
                                                student_visible, content_types, created_by, updated_by)
                VALUES (:id, :c, :key, :name, :description, :icon, :position, :enabled, :visible, :types, :actor, :actor)""")
                .param("id", id).param("c", categoryId).param("key", key).param("name", name)
                .param("description", description(in.description())).param("icon", icon(in.iconKey()))
                .param("position", count).param("enabled", in.enabled() == null || in.enabled())
                .param("visible", in.studentVisible() == null || in.studentVisible())
                .param("types", types(in.contentTypes())).param("actor", actor).update();
        audit.record(actor, "LESSON_SECTION_CREATED", "LESSON_SECTION", id, Map.of("key", key, "name", name));
        return section(id);
    }

    /** Changes everything but the key, which names the section's prompts and stays fixed. */
    @Transactional
    public Section update(UUID sectionId, SectionInput in, UUID actor) {
        UUID categoryId = categoryOfSection(sectionId);
        requireSettings(categoryId, true);
        Section current = section(sectionId);
        if (in.version() == null || current.version() != in.version()) {
            throw new ApiException(ProblemCode.CONFLICT, "Someone else changed this section. Reload to see their changes.");
        }
        if (in.key() != null && !in.key().isBlank() && !in.key().strip().equals(current.key())) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "A section's key can't change; it names its prompts.");
        }
        String name = name(in.name());
        jdbc.sql("""
                UPDATE section_definition
                   SET name = :name, description = :description, icon_key = :icon, enabled = :enabled,
                       student_visible = :visible, content_types = :types, updated_by = :actor, updated_at = now(),
                       version = version + 1
                 WHERE id = :id""")
                .param("id", sectionId).param("name", name).param("description", description(in.description()))
                .param("icon", icon(in.iconKey())).param("enabled", in.enabled() == null || in.enabled())
                .param("visible", in.studentVisible() == null || in.studentVisible())
                .param("types", types(in.contentTypes())).param("actor", actor).update();
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("name", name);
        summary.put("enabled", in.enabled() == null || in.enabled());
        summary.put("studentVisible", in.studentVisible() == null || in.studentVisible());
        audit.record(actor, "LESSON_SECTION_UPDATED", "LESSON_SECTION", sectionId, summary);
        return section(sectionId);
    }

    /** Only a section with no topics can go; its overrides go with it. */
    @Transactional
    public void delete(UUID sectionId, UUID actor) {
        UUID categoryId = categoryOfSection(sectionId);
        requireSettings(categoryId, true);
        Section current = section(sectionId);
        if (current.topics() > 0) {
            throw new ApiException(ProblemCode.CONFLICT, "“" + current.name() + "” has " + current.topics()
                    + (current.topics() == 1 ? " topic" : " topics") + ". Delete them first, or turn the section off.");
        }
        jdbc.sql("DELETE FROM section_definition WHERE id = :id").param("id", sectionId).update();
        renumber(categoryId, sectionsOf(categoryId).stream().map(Section::id).toList());
        audit.record(actor, "LESSON_SECTION_DELETED", "LESSON_SECTION", sectionId, Map.of("key", current.key()));
    }

    /** Puts the sections in the given order; every section of the category must be listed once. */
    @Transactional
    public CategorySections reorder(UUID categoryId, List<UUID> order, UUID actor) {
        requireSettings(categoryId, true);
        List<UUID> current = sectionsOf(categoryId).stream().map(Section::id).toList();
        if (order == null || order.size() != current.size() || !new HashSet<>(order).equals(new HashSet<>(current))) {
            throw new ApiException(ProblemCode.CONFLICT, "The sections changed while you were reordering. Reload and try"
                    + " again.");
        }
        renumber(categoryId, order);
        audit.record(actor, "LESSON_SECTIONS_REORDERED", "CATEGORY", categoryId, Map.of("sections", order.size()));
        return list(categoryId);
    }

    /** Adds the default sections the category is missing, at the end. */
    @Transactional
    public CategorySections addDefaults(UUID categoryId, UUID actor) {
        requireSettings(categoryId, true);
        int added = copyTemplates(categoryId);
        audit.record(actor, "LESSON_SECTION_DEFAULTS_ADDED", "CATEGORY", categoryId, Map.of("added", added));
        return list(categoryId);
    }

    /** Copies the templates the category doesn't have yet (by key), after its own sections. */
    public int copyTemplates(UUID categoryId) {
        int start = jdbc.sql("SELECT count(*) FROM section_definition WHERE category_id = :c").param("c", categoryId)
                .query(Integer.class).single();
        return jdbc.sql("""
                INSERT INTO section_definition (id, category_id, key, name, description, icon_key, position, enabled,
                                                student_visible, content_types)
                SELECT gen_random_uuid(), :c, t.key, t.name, t.description, t.icon_key,
                       :start + row_number() OVER (ORDER BY t.position) - 1, t.enabled, t.student_visible, t.content_types
                  FROM section_definition t
                 WHERE t.category_id IS NULL
                   AND NOT EXISTS (SELECT 1 FROM section_definition s WHERE s.category_id = :c AND s.key = t.key)""")
                .param("c", categoryId).param("start", start).update();
    }

    // ---- overrides and resolution

    /** The sections as an item sees them, in the order that applies there, including those turned off. */
    public ItemSections forItem(UUID nodeId) {
        record Item(UUID id, UUID categoryId, String title, int depth, boolean holdsSections) {
        }
        Item item = jdbc.sql("""
                        SELECT n.id, n.category_id, n.title, t.depth, t.holds_sections
                          FROM learning_node n JOIN node_type t ON t.id = n.type_id WHERE n.id = :id""")
                .param("id", nodeId)
                .query((rs, i) -> new Item(rs.getObject("id", UUID.class), rs.getObject("category_id", UUID.class),
                        rs.getString("title"), rs.getInt("depth"), rs.getBoolean("holds_sections")))
                .optional().orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "Item not found."));
        // the item and everything above it, nearest first
        record Up(UUID id, String title, int up) {
        }
        List<Up> chain = jdbc.sql("""
                        WITH RECURSIVE chain AS (
                            SELECT id, parent_id, title, 0 AS up FROM learning_node WHERE id = :id
                            UNION ALL
                            SELECT n.id, n.parent_id, n.title, c.up + 1 FROM learning_node n JOIN chain c ON n.id = c.parent_id)
                        SELECT id, title, up FROM chain ORDER BY up""")
                .param("id", nodeId)
                .query((rs, i) -> new Up(rs.getObject("id", UUID.class), rs.getString("title"), rs.getInt("up"))).list();
        Map<UUID, Map<UUID, Values>> overrides = new HashMap<>();
        jdbc.sql("SELECT node_id, section_id, enabled, name, position FROM section_override WHERE node_id IN (:ids)")
                .param("ids", chain.stream().map(Up::id).toList())
                .query((ResultSet rs) -> {
                    overrides.computeIfAbsent(rs.getObject("node_id", UUID.class), k -> new HashMap<>())
                            .put(rs.getObject("section_id", UUID.class), new Values((Boolean) rs.getObject("enabled"),
                                    rs.getString("name"), (Integer) rs.getObject("position")));
                });
        List<ItemSection> result = new ArrayList<>();
        for (Section s : sectionsOf(item.categoryId())) {
            Boolean enabled = null;
            String name = null;
            Integer position = null;
            String from = null;
            for (Up up : chain.subList(1, chain.size())) {
                Values v = overrides.getOrDefault(up.id(), Map.of()).get(s.id());
                if (v == null) {
                    continue;
                }
                if (from == null) {
                    from = up.title();
                }
                enabled = enabled == null ? v.enabled() : enabled;
                name = name == null ? v.name() : name;
                position = position == null ? v.position() : position;
            }
            Values inherited = new Values(s.enabled() && (enabled == null || enabled), name == null ? s.name() : name,
                    position == null ? s.position() : position);
            Values own = overrides.getOrDefault(nodeId, Map.of()).get(s.id());
            Values effective = own == null ? inherited : new Values(
                    s.enabled() && (own.enabled() != null ? own.enabled() : inherited.enabled()),
                    own.name() != null ? own.name() : inherited.name(),
                    own.position() != null ? own.position() : inherited.position());
            result.add(new ItemSection(s.id(), s.key(), s.name(), s.iconKey(), s.enabled(), s.studentVisible(),
                    inherited, from, own, effective));
        }
        Map<UUID, Integer> categoryOrder = new HashMap<>();
        sectionsOf(item.categoryId()).forEach(s -> categoryOrder.put(s.id(), s.position()));
        result.sort(Comparator.comparingInt((ItemSection s) -> s.effective().position())
                .thenComparingInt(s -> categoryOrder.get(s.sectionId())));
        return new ItemSections(item.id(), item.categoryId(), item.title(), item.depth(), item.holdsSections(), result);
    }

    /**
     * Replaces the item's own overrides. An entry with nothing set, or one equal to what the item inherits, is not
     * stored, so the item follows later changes above it.
     */
    @Transactional
    public ItemSections saveOverrides(UUID nodeId, List<OverrideInput> input, UUID actor) {
        UUID categoryId = jdbc.sql("SELECT category_id FROM learning_node WHERE id = :id").param("id", nodeId)
                .query(UUID.class).optional().orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "Item not found."));
        requireSettings(categoryId, true);
        Map<UUID, Section> sections = new HashMap<>();
        sectionsOf(categoryId).forEach(s -> sections.put(s.id(), s));
        Set<UUID> seen = new HashSet<>();
        for (OverrideInput o : input) {
            if (o == null || o.sectionId() == null || !sections.containsKey(o.sectionId())) {
                throw new ApiException(ProblemCode.VALIDATION_FAILED, "A section isn't in this category; reload and try"
                        + " again.");
            }
            if (!seen.add(o.sectionId())) {
                throw new ApiException(ProblemCode.VALIDATION_FAILED, "A section is listed twice.");
            }
            if (o.name() != null && (o.name().isBlank() || o.name().strip().length() > 60)) {
                throw new ApiException(ProblemCode.VALIDATION_FAILED, "A section name has 1 to 60 characters.");
            }
            if (o.position() != null && (o.position() < 0 || o.position() > 1000)) {
                throw new ApiException(ProblemCode.VALIDATION_FAILED, "A position is from 0 to 1000.");
            }
        }
        jdbc.sql("DELETE FROM section_override WHERE node_id = :id").param("id", nodeId).update();
        Map<UUID, Values> inherited = new HashMap<>();
        forItem(nodeId).sections().forEach(s -> inherited.put(s.sectionId(), s.inherited()));
        int stored = 0;
        for (OverrideInput o : input) {
            Values from = inherited.get(o.sectionId());
            Boolean enabled = o.enabled() == null || o.enabled().equals(from.enabled()) ? null : o.enabled();
            String name = o.name() == null || o.name().strip().equals(from.name()) ? null : o.name().strip();
            Integer position = o.position() == null || o.position().equals(from.position()) ? null : o.position();
            if (enabled == null && name == null && position == null) {
                continue;
            }
            jdbc.sql("""
                    INSERT INTO section_override (node_id, section_id, category_id, enabled, name, position, updated_by)
                    VALUES (:node, :section, :c, :enabled, :name, :position, :actor)""")
                    .param("node", nodeId).param("section", o.sectionId()).param("c", categoryId)
                    .param("enabled", enabled).param("name", name).param("position", position).param("actor", actor)
                    .update();
            stored++;
        }
        audit.record(actor, "LESSON_SECTION_OVERRIDES_SAVED", "LESSON_NODE", nodeId, Map.of("overrides", stored));
        return forItem(nodeId);
    }

    // ---- helpers

    public List<Section> sectionsOf(UUID categoryId) {
        return jdbc.sql(SELECT_SECTION + " WHERE s.category_id = :c ORDER BY s.position").param("c", categoryId)
                .query(SectionService::sectionRow).list();
    }

    public Section section(UUID sectionId) {
        return jdbc.sql(SELECT_SECTION + " WHERE s.id = :id AND s.category_id IS NOT NULL").param("id", sectionId)
                .query(SectionService::sectionRow).optional()
                .orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "Section not found."));
    }

    private UUID categoryOfSection(UUID sectionId) {
        return jdbc.sql("SELECT category_id FROM section_definition WHERE id = :id AND category_id IS NOT NULL")
                .param("id", sectionId).query(UUID.class).optional()
                .orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "Section not found."));
    }

    private void requireSettings(UUID categoryId, boolean lock) {
        boolean exists = jdbc.sql("SELECT category_id FROM category_learning WHERE category_id = :c"
                        + (lock ? " FOR UPDATE" : ""))
                .param("c", categoryId).query(UUID.class).optional().isPresent();
        if (!exists) {
            throw new ApiException(ProblemCode.NOT_FOUND, "Learning isn't set up for this category yet.");
        }
    }

    private void renumber(UUID categoryId, List<UUID> order) {
        for (int i = 0; i < order.size(); i++) {
            jdbc.sql("UPDATE section_definition SET position = :p, updated_at = now() WHERE id = :id AND category_id = :c"
                            + " AND position <> :p")
                    .param("p", i).param("id", order.get(i)).param("c", categoryId).update();
        }
    }

    private boolean keyTaken(UUID categoryId, String key) {
        return jdbc.sql("SELECT count(*) FROM section_definition WHERE category_id = :c AND key = :k")
                .param("c", categoryId).param("k", key).query(Integer.class).single() > 0;
    }

    private String freeKey(UUID categoryId, String base) {
        String trimmed = base.length() > 36 ? base.substring(0, 36).replaceAll("-+$", "") : base;
        if (trimmed.isEmpty()) {
            trimmed = "section";
        }
        String key = trimmed;
        for (int n = 2; keyTaken(categoryId, key); n++) {
            key = trimmed + "-" + n;
        }
        return key;
    }

    private static String name(String name) {
        if (name == null || name.isBlank() || name.strip().length() > 60) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "Give the section a name of at most 60 characters.");
        }
        return name.strip();
    }

    private static String description(String description) {
        String d = blankToNull(description);
        if (d != null && d.length() > 500) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "A description has at most 500 characters.");
        }
        return d;
    }

    private static String icon(String icon) {
        if (icon == null || icon.isBlank()) {
            return "book-open";
        }
        if (!SectionCatalog.ICONS.contains(icon)) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "Choose one of the offered icons.");
        }
        return icon;
    }

    /** The allowed blocks in the catalogue's order; all of them when none are given. */
    private static String[] types(List<String> requested) {
        if (requested == null) {
            return SectionCatalog.BLOCK_TYPES.stream().map(SectionCatalog.Option::key).toArray(String[]::new);
        }
        for (String t : requested) {
            if (!SectionCatalog.isBlockType(t)) {
                throw new ApiException(ProblemCode.VALIDATION_FAILED, "Unknown block type “" + t + "”.");
            }
        }
        String[] types = SectionCatalog.BLOCK_TYPES.stream().map(SectionCatalog.Option::key)
                .filter(requested::contains).toArray(String[]::new);
        if (types.length == 0) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "Allow at least one kind of block.");
        }
        return types;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    private static final String SELECT_SECTION = """
            SELECT s.id, s.key, s.name, s.description, s.icon_key, s.position, s.enabled, s.student_visible,
                   s.content_types, s.version, (SELECT count(*) FROM section_topic t WHERE t.section_id = s.id) AS topics
              FROM section_definition s""";

    private static Section sectionRow(ResultSet rs, int i) throws SQLException {
        Array types = rs.getArray("content_types");
        return new Section(rs.getObject("id", UUID.class), rs.getString("key"), rs.getString("name"),
                rs.getString("description"), rs.getString("icon_key"), rs.getInt("position"), rs.getBoolean("enabled"),
                rs.getBoolean("student_visible"), Arrays.asList((String[]) types.getArray()), rs.getInt("topics"),
                rs.getInt("version"));
    }
}
