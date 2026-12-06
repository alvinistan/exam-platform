package com.leenex.exam.content.sections;

import com.leenex.exam.content.documents.DocumentService;
import com.leenex.exam.content.support.AuditLog;
import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import com.leenex.exam.platform.web.UuidV7;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The topics inside each section of a subtopic (DESIGN §3.3), for example Learn → Core Explanation, Key Concepts.
 * Only items on the deepest level hold topics. Titles are free text.
 */
@Service
public class TopicService {

    public record Topic(UUID id, UUID sectionId, String title, String description, int position, boolean enabled,
                        boolean studentVisible, int version) {
    }

    /** A section of the subtopic, as it applies there, with its topics. */
    public record SectionTopics(SectionService.ItemSection section, List<Topic> topics) {
    }

    public record ItemTopics(UUID nodeId, UUID categoryId, String title, List<SectionTopics> sections) {
    }

    public record TopicInput(UUID sectionId, String title, String description, Boolean enabled, Boolean studentVisible,
                             Integer version) {
    }

    public record Copied(int items, int created, int skipped) {
    }

    private static final int MAX_COPY_TARGETS = 500;

    private final JdbcClient jdbc;
    private final SectionService sections;
    private final AuditLog audit;
    private final DocumentService documents;

    public TopicService(JdbcClient jdbc, SectionService sections, AuditLog audit, DocumentService documents) {
        this.jdbc = jdbc;
        this.sections = sections;
        this.audit = audit;
        this.documents = documents;
    }

    /** Every section of the subtopic in the order that applies there (turned-off ones too), with its topics. */
    public ItemTopics topics(UUID nodeId) {
        SectionService.ItemSections item = sections.forItem(nodeId);
        requireTopicLevel(item);
        Map<UUID, List<Topic>> bySection = new HashMap<>();
        jdbc.sql(SELECT_TOPIC + " WHERE node_id = :id ORDER BY position").param("id", nodeId)
                .query(TopicService::topicRow).list()
                .forEach(t -> bySection.computeIfAbsent(t.sectionId(), k -> new ArrayList<>()).add(t));
        return new ItemTopics(item.nodeId(), item.categoryId(), item.title(), item.sections().stream()
                .map(s -> new SectionTopics(s, bySection.getOrDefault(s.sectionId(), List.of()))).toList());
    }

    @Transactional
    public Topic create(UUID nodeId, TopicInput in, UUID actor) {
        UUID categoryId = lockCategoryOfNode(nodeId);
        requireTopicLevel(sections.forItem(nodeId));
        if (in.sectionId() == null || !sectionInCategory(in.sectionId(), categoryId)) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "Choose one of this category's sections.");
        }
        int position = count(nodeId, in.sectionId());
        if (position >= SectionCatalog.MAX_TOPICS_PER_SECTION) {
            throw new ApiException(ProblemCode.CONFLICT, "A section can hold at most "
                    + SectionCatalog.MAX_TOPICS_PER_SECTION + " topics.");
        }
        UUID id = UuidV7.generate();
        insert(id, nodeId, in.sectionId(), categoryId, title(in.title()), description(in.description()), position,
                in.enabled() == null || in.enabled(), in.studentVisible() == null || in.studentVisible(), actor);
        audit.record(actor, "LESSON_TOPIC_CREATED", "LESSON_TOPIC", id, Map.of("title", title(in.title())));
        return topic(id);
    }

    @Transactional
    public Topic update(UUID topicId, TopicInput in, UUID actor) {
        Topic current = topic(topicId);
        lockCategoryOfNode(nodeOf(topicId));
        if (in.version() == null || current.version() != in.version()) {
            throw new ApiException(ProblemCode.CONFLICT, "Someone else changed this topic. Reload to see their changes.");
        }
        if (in.sectionId() != null && !in.sectionId().equals(current.sectionId())) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "A topic stays in its section; add a new one instead.");
        }
        String title = title(in.title());
        jdbc.sql("""
                UPDATE section_topic
                   SET title = :title, description = :description, enabled = :enabled, student_visible = :visible,
                       updated_by = :actor, updated_at = now(), version = version + 1
                 WHERE id = :id""")
                .param("id", topicId).param("title", title).param("description", description(in.description()))
                .param("enabled", in.enabled() == null || in.enabled())
                .param("visible", in.studentVisible() == null || in.studentVisible()).param("actor", actor).update();
        audit.record(actor, "LESSON_TOPIC_UPDATED", "LESSON_TOPIC", topicId, Map.of("title", title));
        return topic(topicId);
    }

    /** Moves a topic to {@code position} (0-based, clamped) within its section. */
    @Transactional
    public Topic move(UUID topicId, int position, UUID actor) {
        UUID nodeId = nodeOf(topicId);
        lockCategoryOfNode(nodeId);
        Topic current = topic(topicId);
        List<UUID> order = new ArrayList<>(ids(nodeId, current.sectionId()));
        order.remove(topicId);
        order.add(Math.max(0, Math.min(position, order.size())), topicId);
        renumber(order);
        audit.record(actor, "LESSON_TOPIC_MOVED", "LESSON_TOPIC", topicId, Map.of("position", order.indexOf(topicId)));
        return topic(topicId);
    }

    @Transactional
    public void delete(UUID topicId, UUID actor) {
        UUID nodeId = nodeOf(topicId);
        lockCategoryOfNode(nodeId);
        Topic current = topic(topicId);
        if (documents.lockedVersionsOfTopic(topicId) > 0) {
            throw new ApiException(ProblemCode.CONFLICT, "This topic's lesson was reviewed or published. Hide it "
                    + "instead.");
        }
        // a topic whose lesson is still only a draft goes with its draft
        jdbc.sql("DELETE FROM section_topic WHERE id = :id").param("id", topicId).update();
        renumber(ids(nodeId, current.sectionId()));
        audit.record(actor, "LESSON_TOPIC_DELETED", "LESSON_TOPIC", topicId, Map.of("title", current.title()));
    }

    /**
     * Copies the subtopic's topics to other subtopics of the same category, each after the topics already there. A
     * topic is skipped where the same section already has one with that title (any case), so copying twice adds
     * nothing.
     */
    @Transactional
    public Copied copy(UUID sourceId, List<UUID> targetIds, UUID actor) {
        UUID categoryId = lockCategoryOfNode(sourceId);
        requireTopicLevel(sections.forItem(sourceId));
        Set<UUID> targets = new java.util.LinkedHashSet<>(targetIds == null ? List.of() : targetIds);
        targets.remove(sourceId);
        if (targets.isEmpty() || targets.size() > MAX_COPY_TARGETS) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "Choose between 1 and " + MAX_COPY_TARGETS
                    + " other items to copy to.");
        }
        int fit = jdbc.sql("""
                        SELECT count(*) FROM learning_node n JOIN node_type t ON t.id = n.type_id
                         WHERE n.id IN (:ids) AND n.category_id = :c AND t.holds_sections""")
                .param("ids", targets).param("c", categoryId).query(Integer.class).single();
        if (fit != targets.size()) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "Topics can only be copied to items on the same level"
                    + " in this category.");
        }
        List<Topic> source = jdbc.sql(SELECT_TOPIC + " WHERE node_id = :id ORDER BY position").param("id", sourceId)
                .query(TopicService::topicRow).list();
        int created = 0;
        int skipped = 0;
        for (UUID target : targets) {
            Map<UUID, Set<String>> titles = new HashMap<>();
            Map<UUID, Integer> next = new HashMap<>();
            jdbc.sql("SELECT section_id, title FROM section_topic WHERE node_id = :id").param("id", target)
                    .query((ResultSet rs) -> {
                        UUID section = rs.getObject("section_id", UUID.class);
                        titles.computeIfAbsent(section, k -> new HashSet<>()).add(rs.getString("title")
                                .toLowerCase(Locale.ROOT));
                        next.merge(section, 1, Integer::sum);
                    });
            for (Topic t : source) {
                Set<String> have = titles.computeIfAbsent(t.sectionId(), k -> new HashSet<>());
                int position = next.getOrDefault(t.sectionId(), 0);
                if (!have.add(t.title().toLowerCase(Locale.ROOT)) || position >= SectionCatalog.MAX_TOPICS_PER_SECTION) {
                    skipped++;
                    continue;
                }
                insert(UuidV7.generate(), target, t.sectionId(), categoryId, t.title(), t.description(), position,
                        t.enabled(), t.studentVisible(), actor);
                next.put(t.sectionId(), position + 1);
                created++;
            }
        }
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("items", targets.size());
        summary.put("created", created);
        summary.put("skipped", skipped);
        audit.record(actor, "LESSON_TOPICS_COPIED", "LESSON_NODE", sourceId, summary);
        return new Copied(targets.size(), created, skipped);
    }

    // ---- helpers

    private void insert(UUID id, UUID nodeId, UUID sectionId, UUID categoryId, String title, String description,
                        int position, boolean enabled, boolean visible, UUID actor) {
        jdbc.sql("""
                INSERT INTO section_topic (id, node_id, section_id, category_id, title, description, position, enabled,
                                           student_visible, created_by, updated_by)
                VALUES (:id, :node, :section, :c, :title, :description, :position, :enabled, :visible, :actor, :actor)""")
                .param("id", id).param("node", nodeId).param("section", sectionId).param("c", categoryId)
                .param("title", title).param("description", description).param("position", position)
                .param("enabled", enabled).param("visible", visible).param("actor", actor).update();
    }

    private static void requireTopicLevel(SectionService.ItemSections item) {
        if (!item.holdsSections()) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "Topics belong to items on the deepest level, such as"
                    + " subtopics.");
        }
    }

    private UUID lockCategoryOfNode(UUID nodeId) {
        UUID categoryId = jdbc.sql("SELECT category_id FROM learning_node WHERE id = :id").param("id", nodeId)
                .query(UUID.class).optional().orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "Item not found."));
        jdbc.sql("SELECT category_id FROM category_learning WHERE category_id = :c FOR UPDATE").param("c", categoryId)
                .query(UUID.class).single();
        return categoryId;
    }

    private boolean sectionInCategory(UUID sectionId, UUID categoryId) {
        return jdbc.sql("SELECT count(*) FROM section_definition WHERE id = :id AND category_id = :c")
                .param("id", sectionId).param("c", categoryId).query(Integer.class).single() > 0;
    }

    private UUID nodeOf(UUID topicId) {
        return jdbc.sql("SELECT node_id FROM section_topic WHERE id = :id").param("id", topicId).query(UUID.class)
                .optional().orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "Topic not found."));
    }

    private Topic topic(UUID topicId) {
        return jdbc.sql(SELECT_TOPIC + " WHERE id = :id").param("id", topicId).query(TopicService::topicRow).optional()
                .orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "Topic not found."));
    }

    private int count(UUID nodeId, UUID sectionId) {
        return jdbc.sql("SELECT count(*) FROM section_topic WHERE node_id = :n AND section_id = :s")
                .param("n", nodeId).param("s", sectionId).query(Integer.class).single();
    }

    private List<UUID> ids(UUID nodeId, UUID sectionId) {
        return jdbc.sql("SELECT id FROM section_topic WHERE node_id = :n AND section_id = :s ORDER BY position, created_at")
                .param("n", nodeId).param("s", sectionId).query(UUID.class).list();
    }

    private void renumber(List<UUID> order) {
        for (int i = 0; i < order.size(); i++) {
            jdbc.sql("UPDATE section_topic SET position = :p WHERE id = :id AND position <> :p")
                    .param("p", i).param("id", order.get(i)).update();
        }
    }

    private static String title(String title) {
        if (title == null || title.isBlank() || title.strip().length() > 200) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "Give the topic a title of at most 200 characters.");
        }
        return title.strip();
    }

    private static String description(String description) {
        if (description == null || description.isBlank()) {
            return null;
        }
        if (description.strip().length() > 2000) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "A description has at most 2000 characters.");
        }
        return description.strip();
    }

    private static final String SELECT_TOPIC = """
            SELECT id, section_id, title, description, position, enabled, student_visible, version FROM section_topic""";

    private static Topic topicRow(ResultSet rs, int i) throws SQLException {
        return new Topic(rs.getObject("id", UUID.class), rs.getObject("section_id", UUID.class), rs.getString("title"),
                rs.getString("description"), rs.getInt("position"), rs.getBoolean("enabled"),
                rs.getBoolean("student_visible"), rs.getInt("version"));
    }
}
