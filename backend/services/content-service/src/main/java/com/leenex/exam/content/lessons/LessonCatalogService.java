package com.leenex.exam.content.lessons;

import com.leenex.exam.content.display.DisplayService;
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

/**
 * What students and visitors may see of the lesson trees: categories with Learning turned on, and nodes that are
 * published together with every ancestor (DESIGN §4.1). Nothing about drafts, hidden items or settings leaves here.
 */
@Service
public class LessonCatalogService {

    /** A level as students see it. */
    public record PublicLevel(int depth, String key, String name, String pluralName, boolean chapter, boolean sections) {
    }

    /**
     * @param free chapters only: inside the category's free allowance (or marked free); null on other levels. Paid
     *             chapters are locked once lesson content exists (Learning Phase 5).
     */
    public record PublicNode(UUID id, UUID parentId, int depth, String title, String slug, String description,
                             int position, String externalId, Boolean free) {
    }

    public record CategoryView(UUID categoryId) {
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
                               boolean preview, List<PageSection> sections, Neighbour previous, Neighbour next) {
    }

    /** Whether the student's plan unlocks this category's paid chapters (free ones are open to every student). */
    public record CategoryAccess(UUID categoryId, boolean paidChapters, String reason, java.time.OffsetDateTime until) {
    }

    private record Visible(List<Level> levels, int freeCount, Map<UUID, Node> byId, List<Node> nodes) {
    }

    private final JdbcClient jdbc;
    private final TreeService tree;
    private final SectionService sections;
    private final DisplayService display;
    private final LearningAccessClient access;

    public LessonCatalogService(JdbcClient jdbc, TreeService tree, SectionService sections, DisplayService display,
                                LearningAccessClient access) {
        this.jdbc = jdbc;
        this.tree = tree;
        this.sections = sections;
        this.display = display;
        this.access = access;
    }

    /** Categories with Learning turned on and at least one published top-level item. */
    public List<CategoryView> categories() {
        return jdbc.sql("""
                        SELECT c.category_id FROM category_learning c
                         WHERE c.enabled
                           AND EXISTS (SELECT 1 FROM learning_node n JOIN node_type t ON t.id = n.type_id
                                        WHERE n.category_id = c.category_id AND t.depth = 0 AND n.state = 'PUBLISHED')
                         ORDER BY c.created_at""")
                .query(UUID.class).list().stream().map(CategoryView::new).toList();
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
        return page(categoryId, n, v, reason, false);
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
        return page(categoryId, n, v, null, true);
    }

    public CategoryAccess categoryAccess(UUID categoryId, UUID studentId) {
        visible(categoryId);
        LearningAccessClient.Decision d = access.decide(studentId, categoryId);
        return new CategoryAccess(categoryId, d.allowed(), d.reason(), d.until());
    }

    private SubtopicPage page(UUID categoryId, Node n, Visible v, String lockedReason, boolean preview) {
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
                at >= 0 && at < pages.size() - 1 ? neighbour(pages.get(at + 1), v) : null);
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
                        .filter(s -> s.depth() == chapterDepth && java.util.Objects.equals(s.parentId(), n.parentId()))
                        .sorted(Comparator.comparingInt(Node::position)).toList();
                free = siblings.indexOf(n) < v.freeCount();
            }
        }
        return new PublicNode(n.id(), n.parentId(), n.depth(), n.title(), n.slug(), n.description(), n.position(),
                n.externalId(), free);
    }

    private static int chapterDepth(List<Level> levels) {
        return levels.stream().filter(Level::holdsDisplaySettings).mapToInt(Level::depth).findFirst()
                .orElse(levels.size() - 1);
    }

    private static List<PublicLevel> levels(List<Level> levels) {
        return levels.stream().map(l -> new PublicLevel(l.depth(), l.key(), l.name(), l.pluralName(),
                l.holdsDisplaySettings(), l.holdsSections())).toList();
    }

    private static ApiException notFound() {
        return new ApiException(ProblemCode.NOT_FOUND, "Not found.");
    }
}
