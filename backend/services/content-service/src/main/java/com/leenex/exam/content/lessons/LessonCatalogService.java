package com.leenex.exam.content.lessons;

import com.leenex.exam.content.display.DisplayService;
import com.leenex.exam.content.media.LessonMediaService;
import com.leenex.exam.content.sections.SectionService;
import com.leenex.exam.content.settings.LearningSettingsService;
import com.leenex.exam.content.settings.Level;
import com.leenex.exam.content.tree.Node;
import com.leenex.exam.content.tree.TreeService;
import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * What students and visitors may see of the lesson trees: categories with Learning turned on, and nodes that are
 * published together with every ancestor (DESIGN §4.1). Nothing about drafts, hidden items or settings leaves here.
 */
@Service
public class LessonCatalogService {

    /** A level as students see it. */
    public record PublicLevel(int depth, String key, String name, String pluralName, boolean chapter, boolean sections,
                              boolean part) {
    }

    /**
     * @param free chapters only: inside the category's free allowance (or marked free); null on other levels. Paid
     *             chapters are locked once lesson content exists (Learning Phase 5).
     */
    public record PublicNode(UUID id, UUID parentId, int depth, String title, String slug, String description,
                             int position, String externalId, Boolean free) {
    }

    /** A section students see in a category: the section cards on a chapter page (owner request, 7 Dec 2026). */
    public record SectionSummary(UUID id, String key, String name, String description, String iconKey) {
    }

    /** @param sections the category's sections students see, in order (an item may still hide one of them) */
    public record CategoryView(UUID categoryId, List<SectionSummary> sections) {
    }

    public record TreeView(UUID categoryId, List<PublicLevel> levels, List<PublicNode> nodes) {
    }

    /** @param display the chapter's page layout (Scroll or Accordion) */
    public record ChapterView(UUID categoryId, List<PublicLevel> levels, List<PublicNode> path, PublicNode chapter,
                              List<PublicNode> nodes, DisplayService.Display display) {
    }

    /** @param description left out while the chapter is locked */
    public record PageTopic(UUID id, String title, String description) {
    }

    public record PageSection(UUID id, String key, String name, String iconKey, List<PageTopic> topics) {
    }

    public record Neighbour(UUID id, String title, UUID chapterId) {
    }

    /**
     * A subtopic's learning page (DESIGN §4, §7).
     *
     * @param access  OPEN, or LOCKED (titles, sections and topic titles only; never bodies)
     * @param reason  why it is locked: NO_PLAN, PLAN_EXCLUDES_LEARNING or UNAVAILABLE (couldn't check); null if open
     * @param preview true when an admin previews it (drafts included, no access check)
     */
    public record SubtopicPage(UUID categoryId, List<PublicLevel> levels, List<PublicNode> path, PublicNode chapter,
                               PublicNode subtopic, DisplayService.Display display, String access, String reason,
                               boolean preview, List<PageSection> sections, Neighbour previous, Neighbour next,
                               Progress progress, boolean bookmarked) {
    }

    /**
     * Topics a student finished out of those with a published lesson on the sections they see (Learning Phase 10).
     * Counted from topic_progress, never stored.
     */
    public record Progress(int completed, int total) {
    }

    /** A subtopic's progress for a student (the chapter page). */
    public record NodeProgress(UUID nodeId, int completed, int total) {
    }

    /** A topic a signed-in student may read now: visible, on a shown section, open to them (Phase 10). */
    public record ReadableTopic(UUID categoryId, UUID nodeId, String nodeExternalId, UUID topicId, String sectionKey,
                                Integer publishedVersion) {
    }

    /** Whether the student's plan unlocks this category's paid chapters (free ones are open to every student). */
    public record CategoryAccess(UUID categoryId, boolean paidChapters, String reason, java.time.OffsetDateTime until) {
    }

    private record Visible(List<Level> levels, int freeCount, Map<UUID, Node> byId, List<Node> nodes) {
    }

    /**
     * A topic's lesson as a student reads it (Learning Phase 9).
     *
     * @param status PUBLISHED for students; in an admin preview, the status of the newest version shown
     */
    public record Lesson(int versionNumber, String status, JsonNode body, java.time.OffsetDateTime publishedAt) {
    }

    /**
     * A topic of a section with its lesson, or {@code lesson} null while it is being written.
     *
     * @param completedVersion the published version the student marked done, or null (always null in a preview)
     * @param bookmarked       whether the student saved this topic
     */
    public record TopicLesson(UUID id, String title, String description, Lesson lesson, Integer completedVersion,
                              boolean bookmarked) {
    }

    /** A file a lesson uses, as students get it: what to show and a short-lived signed link, nothing internal. */
    public record LessonFile(String key, String contentType, Integer width, Integer height, int sizeBytes,
                             String fileName, String altText, String caption, String attribution, String url) {
    }

    public record SectionLessons(UUID nodeId, UUID sectionId, boolean preview, List<TopicLesson> topics,
                                 Map<String, LessonFile> media) {
    }

    private final JdbcClient jdbc;
    private final TreeService tree;
    private final SectionService sections;
    private final DisplayService display;
    private final LearningAccessClient access;
    private final LessonMediaService media;
    private final JsonMapper json;

    public LessonCatalogService(JdbcClient jdbc, TreeService tree, SectionService sections, DisplayService display,
                                LearningAccessClient access, LessonMediaService media, JsonMapper json) {
        this.jdbc = jdbc;
        this.tree = tree;
        this.sections = sections;
        this.display = display;
        this.access = access;
        this.media = media;
        this.json = json;
    }

    /** Categories with Learning turned on and at least one published top-level item. */
    public List<CategoryView> categories() {
        return jdbc.sql("""
                        SELECT c.category_id FROM category_learning c
                         WHERE c.enabled
                           AND EXISTS (SELECT 1 FROM learning_node n JOIN node_type t ON t.id = n.type_id
                                        WHERE n.category_id = c.category_id AND t.depth = 0 AND n.state = 'PUBLISHED')
                         ORDER BY c.created_at""")
                .query(UUID.class).list().stream()
                .map(c -> new CategoryView(c, jdbc.sql("""
                                SELECT id, key, name, description, icon_key FROM section_definition
                                 WHERE category_id = :c AND enabled AND student_visible ORDER BY position""")
                        .param("c", c)
                        .query((rs, i) -> new SectionSummary(rs.getObject("id", UUID.class), rs.getString("key"),
                                rs.getString("name"), rs.getString("description"), rs.getString("icon_key")))
                        .list()))
                .toList();
    }

    /** The published tree from the top down to the chapter level. */
    public TreeView category(UUID categoryId) {
        Visible v = visible(categoryId);
        int chapterDepth = chapterDepth(v.levels());
        List<PublicNode> nodes = v.nodes().stream().filter(n -> n.depth() <= chapterDepth)
                .map(n -> view(n, v, chapterDepth)).toList();
        return new TreeView(categoryId, levels(v.levels()), nodes);
    }

    /** One published chapter: the items above it and everything published inside it. */
    public ChapterView chapter(UUID nodeId) {
        UUID categoryId = jdbc.sql("SELECT category_id FROM learning_node WHERE id = :id").param("id", nodeId)
                .query(UUID.class).optional().orElseThrow(LessonCatalogService::notFound);
        Visible v = visible(categoryId);
        int chapterDepth = chapterDepth(v.levels());
        Node chapter = v.byId().get(nodeId);
        if (chapter == null || chapter.depth() != chapterDepth) {
            throw notFound();
        }
        List<PublicNode> path = new ArrayList<>();
        for (UUID p = chapter.parentId(); p != null; p = v.byId().get(p).parentId()) {
            path.addFirst(view(v.byId().get(p), v, chapterDepth));
        }
        Set<UUID> inside = new HashSet<>(Set.of(nodeId));
        List<PublicNode> nodes = new ArrayList<>();
        for (Node n : v.nodes()) { // parents come before children
            if (n.parentId() != null && inside.contains(n.parentId())) {
                inside.add(n.id());
                nodes.add(view(n, v, chapterDepth));
            }
        }
        DisplayService.Display layout = display.effectiveFor(nodeId);
        return new ChapterView(categoryId, levels(v.levels()), path, view(chapter, v, chapterDepth), nodes,
                new DisplayService.Display(layout.mode(), layout.accordionSingleOpen(), null));
    }

    /**
     * A published subtopic for a signed-in student. A free chapter is open; any other asks subscription-service, and
     * stays locked when it can't be asked (fail closed).
     */
    public SubtopicPage subtopic(UUID nodeId, UUID studentId) {
        UUID categoryId = categoryOf(nodeId);
        Visible v = visible(categoryId);
        Node n = v.byId().get(nodeId);
        if (n == null || n.depth() != sectionDepth(v.levels())) {
            throw notFound();
        }
        PublicNode chapter = chapterOf(n, v);
        String reason = null;
        if (!Boolean.TRUE.equals(chapter.free())) {
            LearningAccessClient.Decision d = access.decide(studentId, categoryId);
            reason = d.allowed() ? null : d.reason();
        }
        return page(categoryId, n, v, reason, false, studentId);
    }

    /** What a student would see, for an admin: any state, no access check (Admin → Learning → Preview). */
    public SubtopicPage preview(UUID nodeId) {
        UUID categoryId = categoryOf(nodeId);
        List<Level> levels = LearningSettingsService.levelsOf(jdbc, categoryId);
        Integer freeCount = jdbc.sql("SELECT free_chapter_count FROM category_learning WHERE category_id = :c")
                .param("c", categoryId).query(Integer.class).single();
        Map<UUID, Node> byId = new HashMap<>();
        List<Node> all = tree.nodesOf(categoryId);
        all.forEach(x -> byId.put(x.id(), x));
        Visible v = new Visible(levels, freeCount, byId, readingOrder(all));
        Node n = byId.get(nodeId);
        if (levels.isEmpty() || n == null || n.depth() != sectionDepth(levels)) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "Preview a " + levels.getLast().name().toLowerCase()
                    + "; that's where sections and topics are.");
        }
        return page(categoryId, n, v, null, true, null);
    }

    /**
     * The published lessons of one section of a subtopic, for a signed-in student, with the same access rule as the
     * page: a free chapter is open, any other needs a plan that includes Learning (asked fresh; fail closed). A locked
     * section returns nothing of its lessons.
     */
    public SectionLessons sectionLessons(UUID nodeId, UUID sectionId, UUID studentId) {
        UUID categoryId = categoryOf(nodeId);
        Visible v = visible(categoryId);
        Node n = visiblePage(nodeId, v);
        requireShownSection(nodeId, sectionId);
        requireAccess(categoryId, n, v, studentId);
        return lessons(categoryId, nodeId, sectionId, studentId);
    }

    /**
     * A topic a signed-in student may read now (Phase 10: progress and bookmarks): enabled and visible, on a published
     * subtopic, in a section shown there, and open to them. 404 otherwise; 403 SUBSCRIPTION_REQUIRED when locked.
     */
    public ReadableTopic readableTopic(UUID topicId, UUID studentId, boolean needAccess) {
        record Row(UUID nodeId, UUID sectionId, String sectionKey) {
        }
        Row row = jdbc.sql("""
                        SELECT t.node_id, t.section_id, s.key FROM section_topic t
                          JOIN section_definition s ON s.id = t.section_id
                         WHERE t.id = :t AND t.enabled AND t.student_visible""")
                .param("t", topicId)
                .query((rs, i) -> new Row(rs.getObject("node_id", UUID.class), rs.getObject("section_id", UUID.class),
                        rs.getString("key")))
                .optional().orElseThrow(LessonCatalogService::notFound);
        UUID categoryId = categoryOf(row.nodeId());
        Visible v = visible(categoryId);
        Node n = visiblePage(row.nodeId(), v);
        requireShownSection(row.nodeId(), row.sectionId());
        if (needAccess) {
            requireAccess(categoryId, n, v, studentId);
        }
        Integer published = jdbc.sql("""
                        SELECT v.number FROM content_document d
                          JOIN document_version v ON v.document_id = d.id AND v.status = 'PUBLISHED'
                         WHERE d.section_topic_id = :t""")
                .param("t", topicId).query(Integer.class).optional().orElse(null);
        return new ReadableTopic(categoryId, n.id(), n.externalId(), topicId, row.sectionKey(), published);
    }

    /** A published subtopic's titles for a bookmark list: its chapter and the topics students see on it. */
    public record SubtopicTitles(UUID chapterId, String chapterTitle, String title, String externalId,
                                 Map<UUID, String> topics) {
    }

    /** 404 when the subtopic is no longer published (or its chapter or anything above it isn't). */
    public SubtopicTitles subtopicTitles(UUID nodeId) {
        UUID categoryId = categoryOf(nodeId);
        Visible v = visible(categoryId);
        Node n = visiblePage(nodeId, v);
        PublicNode chapter = chapterOf(n, v);
        Set<UUID> shown = sections.forItem(nodeId).sections().stream().filter(s -> s.shown() && s.studentVisible())
                .map(SectionService.ItemSection::sectionId).collect(java.util.stream.Collectors.toSet());
        Map<UUID, String> topics = new java.util.LinkedHashMap<>();
        jdbc.sql("""
                        SELECT id, section_id, title FROM section_topic
                         WHERE node_id = :n AND enabled AND student_visible ORDER BY position""")
                .param("n", nodeId)
                .query((rs, i) -> {
                    if (shown.contains(rs.getObject("section_id", UUID.class))) {
                        topics.put(rs.getObject("id", UUID.class), rs.getString("title"));
                    }
                    return null;
                })
                .list();
        return new SubtopicTitles(chapter.id(), chapter.title(), n.title(), n.externalId(), topics);
    }

    /** A published subtopic a student can open (no access check; Phase 10 bookmarks of locked pages are fine). */
    public UUID visibleSubtopic(UUID nodeId) {
        UUID categoryId = categoryOf(nodeId);
        visiblePage(nodeId, visible(categoryId));
        return categoryId;
    }

    /** The subtopics of a published chapter, with the student's progress on each. */
    public List<NodeProgress> chapterProgress(UUID chapterId, UUID studentId) {
        ChapterView view = chapter(chapterId);
        int deepest = view.levels().stream().filter(PublicLevel::sections).findFirst().map(PublicLevel::depth).orElse(-1);
        List<UUID> pages = view.nodes().stream().filter(x -> x.depth() == deepest).map(PublicNode::id).toList();
        Map<UUID, Progress> counts = progress(pages, studentId);
        return pages.stream().map(id -> {
            Progress p = counts.getOrDefault(id, new Progress(0, 0));
            return new NodeProgress(id, p.completed(), p.total());
        }).toList();
    }

    /** Every published chapter of a category that has published lessons, with how many of them the student finished. */
    public List<NodeProgress> categoryProgress(UUID categoryId, UUID studentId) {
        Visible v = visible(categoryId);
        int chapterDepth = chapterDepth(v.levels());
        int deepest = sectionDepth(v.levels());
        Map<UUID, UUID> chapterOf = new java.util.LinkedHashMap<>();
        for (Node n : v.nodes()) {
            if (n.depth() == deepest) {
                Node c = n;
                while (c.depth() > chapterDepth) {
                    c = v.byId().get(c.parentId());
                }
                chapterOf.put(n.id(), c.id());
            }
        }
        Map<UUID, Progress> counts = progress(List.copyOf(chapterOf.keySet()), studentId);
        Map<UUID, NodeProgress> out = new java.util.LinkedHashMap<>();
        chapterOf.forEach((page, chapter) -> {
            Progress p = counts.get(page);
            if (p != null && p.total() > 0) {
                out.merge(chapter, new NodeProgress(chapter, p.completed(), p.total()), (a, b) ->
                        new NodeProgress(chapter, a.completed() + b.completed(), a.total() + b.total()));
            }
        });
        return List.copyOf(out.values());
    }

    /**
     * Per subtopic: topics with a published lesson on the sections the student sees, and how many they finished.
     * {@code studentId} null counts nothing finished (a preview).
     */
    Map<UUID, Progress> progress(List<UUID> nodeIds, UUID studentId) {
        Map<UUID, Progress> out = new HashMap<>();
        if (nodeIds.isEmpty()) {
            return out;
        }
        Map<UUID, Set<UUID>> shown = new HashMap<>();
        for (UUID id : nodeIds) {
            shown.put(id, sections.forItem(id).sections().stream().filter(s -> s.shown() && s.studentVisible())
                    .map(SectionService.ItemSection::sectionId).collect(java.util.stream.Collectors.toSet()));
        }
        Map<UUID, int[]> counts = new HashMap<>();
        jdbc.sql("""
                        SELECT t.node_id, t.section_id, (p.student_id IS NOT NULL) AS done
                          FROM section_topic t
                          JOIN content_document d ON d.section_topic_id = t.id
                          JOIN document_version v ON v.document_id = d.id AND v.status = 'PUBLISHED'
                          LEFT JOIN topic_progress p ON p.section_topic_id = t.id AND p.student_id = CAST(:s AS uuid)
                         WHERE t.node_id = ANY(:nodes) AND t.enabled AND t.student_visible""")
                .param("s", studentId).param("nodes", nodeIds.toArray(new UUID[0]))
                .query((rs, i) -> {
                    UUID node = rs.getObject("node_id", UUID.class);
                    if (shown.getOrDefault(node, Set.of()).contains(rs.getObject("section_id", UUID.class))) {
                        int[] c = counts.computeIfAbsent(node, k -> new int[2]);
                        c[1]++;
                        if (rs.getBoolean("done")) {
                            c[0]++;
                        }
                    }
                    return null;
                })
                .list();
        counts.forEach((k, c) -> out.put(k, new Progress(c[0], c[1])));
        return out;
    }

    private Node visiblePage(UUID nodeId, Visible v) {
        Node n = v.byId().get(nodeId);
        if (n == null || n.depth() != sectionDepth(v.levels())) {
            throw notFound();
        }
        return n;
    }

    private void requireAccess(UUID categoryId, Node n, Visible v, UUID studentId) {
        PublicNode chapter = chapterOf(n, v);
        if (!Boolean.TRUE.equals(chapter.free())) {
            LearningAccessClient.Decision d = access.decide(studentId, categoryId);
            if (!d.allowed()) {
                throw new ApiException(ProblemCode.SUBSCRIPTION_REQUIRED,
                        "UNAVAILABLE".equals(d.reason()) ? "We couldn't check your plan just now; please try again."
                                : "This chapter's lessons are included with a plan that includes Learning.",
                        Map.of("reason", d.reason() == null ? "NO_PLAN" : d.reason()));
            }
        }
    }

    /**
     * An admin's preview of a section: the newest version of each topic in any state (a draft first, then one in
     * review or approved, then the published one), labelled with its status. No access check (ADMIN only).
     */
    public SectionLessons previewSection(UUID nodeId, UUID sectionId) {
        UUID categoryId = categoryOf(nodeId);
        boolean section = jdbc.sql("SELECT EXISTS (SELECT 1 FROM section_definition WHERE id = :s AND category_id = :c)")
                .param("s", sectionId).param("c", categoryId).query(Boolean.class).single();
        if (!section) {
            throw notFound();
        }
        return lessons(categoryId, nodeId, sectionId, null);
    }

    private void requireShownSection(UUID nodeId, UUID sectionId) {
        boolean shown = sections.forItem(nodeId).sections().stream()
                .anyMatch(s -> s.sectionId().equals(sectionId) && s.shown() && s.studentVisible());
        if (!shown) {
            throw notFound();
        }
    }

    /** {@code studentId} null is the admin preview. */
    private SectionLessons lessons(UUID categoryId, UUID nodeId, UUID sectionId, UUID studentId) {
        boolean preview = studentId == null;
        String versions = preview ? """
                LEFT JOIN LATERAL (SELECT x.* FROM document_version x
                                    WHERE x.document_id = d.id AND x.status IN ('DRAFT', 'IN_REVIEW', 'APPROVED', 'PUBLISHED')
                                    ORDER BY CASE x.status WHEN 'DRAFT' THEN 0 WHEN 'IN_REVIEW' THEN 1 WHEN 'APPROVED' THEN 1
                                             ELSE 2 END
                                    LIMIT 1) v ON true"""
                : "LEFT JOIN document_version v ON v.document_id = d.id AND v.status = 'PUBLISHED'";
        List<String> keys = new ArrayList<>();
        List<TopicLesson> topics = jdbc.sql("""
                        SELECT t.id, t.title, t.description, v.number, v.status, v.body, v.media_keys,
                               (SELECT max(e.created_at) FROM version_event e
                                 WHERE e.version_id = v.id AND e.action IN ('PUBLISHED', 'ROLLED_BACK')) AS published_at,
                               (SELECT p.version_number FROM topic_progress p
                                 WHERE p.section_topic_id = t.id AND p.student_id = CAST(:student AS uuid)) AS completed_version,
                               EXISTS (SELECT 1 FROM bookmark b WHERE b.section_topic_id = t.id
                                        AND b.student_id = CAST(:student AS uuid)) AS bookmarked
                          FROM section_topic t
                          LEFT JOIN content_document d ON d.section_topic_id = t.id
                        """ + versions + """

                         WHERE t.node_id = :n AND t.section_id = :s AND t.enabled AND (t.student_visible OR :preview)
                         ORDER BY t.position""")
                .param("n", nodeId).param("s", sectionId).param("preview", preview).param("student", studentId)
                .query((rs, i) -> {
                    Lesson lesson = null;
                    if (rs.getObject("number") != null) {
                        keys.addAll(LessonMediaService.strings(rs.getArray("media_keys")));
                        lesson = new Lesson(rs.getInt("number"), rs.getString("status"), json.readTree(rs.getString("body")),
                                rs.getObject("published_at", java.time.OffsetDateTime.class));
                    }
                    return new TopicLesson(rs.getObject("id", UUID.class), rs.getString("title"),
                            rs.getString("description"), lesson, (Integer) rs.getObject("completed_version"),
                            rs.getBoolean("bookmarked"));
                })
                .list();
        Map<String, LessonFile> files = new java.util.LinkedHashMap<>();
        media.byKeys(categoryId, keys).forEach((k, m) -> files.put(k, new LessonFile(m.key(), m.contentType(), m.width(),
                m.height(), m.sizeBytes(), m.fileName(), m.altText(), m.caption(), m.attribution(), m.url())));
        return new SectionLessons(nodeId, sectionId, preview, topics, files);
    }

    public CategoryAccess categoryAccess(UUID categoryId, UUID studentId) {
        visible(categoryId);
        LearningAccessClient.Decision d = access.decide(studentId, categoryId);
        return new CategoryAccess(categoryId, d.allowed(), d.reason(), d.until());
    }

    private SubtopicPage page(UUID categoryId, Node n, Visible v, String lockedReason, boolean preview, UUID studentId) {
        int chapterDepth = chapterDepth(v.levels());
        List<PublicNode> path = new ArrayList<>();
        for (UUID p = n.parentId(); p != null; p = v.byId().get(p).parentId()) {
            path.addFirst(view(v.byId().get(p), v, chapterDepth));
        }
        PublicNode chapter = chapterOf(n, v);
        boolean locked = lockedReason != null;
        Map<UUID, List<PageTopic>> topics = new HashMap<>();
        jdbc.sql("""
                        SELECT id, section_id, title, description FROM section_topic
                         WHERE node_id = :id AND enabled AND student_visible ORDER BY position""")
                .param("id", n.id())
                .query((rs, i) -> topics.computeIfAbsent(rs.getObject("section_id", UUID.class), k -> new ArrayList<>())
                        .add(new PageTopic(rs.getObject("id", UUID.class), rs.getString("title"),
                                locked ? null : rs.getString("description"))))
                .list();
        List<PageSection> shown = sections.forItem(n.id()).sections().stream()
                .filter(s -> s.shown() && s.studentVisible())
                .map(s -> new PageSection(s.sectionId(), s.key(), s.effective().name(), s.iconKey(),
                        topics.getOrDefault(s.sectionId(), List.of())))
                .toList();
        int sectionDepth = sectionDepth(v.levels());
        List<Node> pages = v.nodes().stream().filter(x -> x.depth() == sectionDepth).toList();
        int at = pages.indexOf(n);
        return new SubtopicPage(categoryId, levels(v.levels()), path, chapter,
                view(n, v, chapterDepth), display.effectiveFor(chapter.id()), locked ? "LOCKED" : "OPEN", lockedReason,
                preview, shown, at > 0 ? neighbour(pages.get(at - 1), v) : null,
                at >= 0 && at < pages.size() - 1 ? neighbour(pages.get(at + 1), v) : null,
                progress(List.of(n.id()), studentId).getOrDefault(n.id(), new Progress(0, 0)),
                studentId != null && jdbc.sql("""
                                SELECT EXISTS (SELECT 1 FROM bookmark WHERE student_id = :s AND node_id = :n
                                                AND section_topic_id IS NULL)""")
                        .param("s", studentId).param("n", n.id()).query(Boolean.class).single());
    }

    private Neighbour neighbour(Node n, Visible v) {
        return new Neighbour(n.id(), n.title(), chapterOf(n, v).id());
    }

    /** The node's ancestor on the chapter level, or the node itself when it is on that level. */
    private PublicNode chapterOf(Node n, Visible v) {
        int chapterDepth = chapterDepth(v.levels());
        Node c = n;
        while (c.depth() > chapterDepth) {
            c = v.byId().get(c.parentId());
        }
        return view(c, v, chapterDepth);
    }

    private UUID categoryOf(UUID nodeId) {
        return jdbc.sql("SELECT category_id FROM learning_node WHERE id = :id").param("id", nodeId)
                .query(UUID.class).optional().orElseThrow(LessonCatalogService::notFound);
    }

    private static int sectionDepth(List<Level> levels) {
        return levels.isEmpty() ? -1 : levels.getLast().depth();
    }

    private Visible visible(UUID categoryId) {
        Integer freeCount = jdbc.sql("SELECT free_chapter_count FROM category_learning WHERE category_id = :c AND enabled")
                .param("c", categoryId).query(Integer.class).optional().orElseThrow(LessonCatalogService::notFound);
        List<Level> levels = LearningSettingsService.levelsOf(jdbc, categoryId);
        if (levels.isEmpty()) {
            throw notFound();
        }
        Map<UUID, Node> byId = new HashMap<>();
        List<Node> nodes = new ArrayList<>();
        for (Node n : tree.nodesOf(categoryId)) { // ordered by depth, so a parent is decided before its children
            boolean parentVisible = n.parentId() == null || byId.containsKey(n.parentId());
            if (n.published() && parentVisible) {
                byId.put(n.id(), n);
                nodes.add(n);
            }
        }
        return new Visible(levels, freeCount, byId, readingOrder(nodes));
    }

    /** Depth-first: each item followed by everything inside it, siblings by position (the order a reader meets them). */
    private static List<Node> readingOrder(List<Node> nodes) {
        Map<UUID, List<Node>> children = new HashMap<>();
        List<Node> roots = new ArrayList<>();
        for (Node n : nodes) {
            (n.parentId() == null ? roots : children.computeIfAbsent(n.parentId(), k -> new ArrayList<>())).add(n);
        }
        List<Node> ordered = new ArrayList<>(nodes.size());
        java.util.ArrayDeque<Node> stack = new java.util.ArrayDeque<>();
        roots.sort(Comparator.comparingInt(Node::position).reversed());
        roots.forEach(stack::push);
        while (!stack.isEmpty()) {
            Node n = stack.pop();
            ordered.add(n);
            List<Node> kids = new ArrayList<>(children.getOrDefault(n.id(), List.of()));
            kids.sort(Comparator.comparingInt(Node::position).reversed());
            kids.forEach(stack::push);
        }
        return ordered;
    }

    private static PublicNode view(Node n, Visible v, int chapterDepth) {
        Boolean free = null;
        if (n.depth() == chapterDepth) {
            if (n.freeOverride() != null) {
                free = n.freeOverride();
            } else {
                List<Node> siblings = v.nodes().stream()
                        .filter(s -> s.depth() == chapterDepth
                                && java.util.Objects.equals(subjectOf(s, v), subjectOf(n, v)))
                        .toList(); // in reading order: every part of the subject after the one before it
                free = siblings.indexOf(n) < v.freeCount();
            }
        }
        return new PublicNode(n.id(), n.parentId(), n.depth(), n.title(), n.slug(), n.description(), n.position(),
                n.externalId(), free);
    }

    /** The item a chapter's free allowance is counted in: the one above it, or above that when it is only a part. */
    private static UUID subjectOf(Node chapter, Visible v) {
        Node parent = chapter.parentId() == null ? null : v.byId().get(chapter.parentId());
        return parent != null && v.levels().get(parent.depth()).dividesParent() ? parent.parentId() : chapter.parentId();
    }

    private static int chapterDepth(List<Level> levels) {
        return levels.stream().filter(Level::holdsDisplaySettings).mapToInt(Level::depth).findFirst()
                .orElse(levels.size() - 1);
    }

    private static List<PublicLevel> levels(List<Level> levels) {
        return levels.stream().map(l -> new PublicLevel(l.depth(), l.key(), l.name(), l.pluralName(),
                l.holdsDisplaySettings(), l.holdsSections(), l.dividesParent())).toList();
    }

    private static ApiException notFound() {
        return new ApiException(ProblemCode.NOT_FOUND, "Not found.");
    }
}
