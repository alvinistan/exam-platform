package com.leenex.exam.content.tree;

import com.leenex.exam.content.settings.LearningSettingsService;
import com.leenex.exam.content.settings.Level;
import com.leenex.exam.content.documents.DocumentService;
import com.leenex.exam.content.support.AuditLog;
import com.leenex.exam.content.support.Slugs;
import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import com.leenex.exam.platform.web.UuidV7;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The lesson tree of a category (DESIGN §3.2). Every change locks the category's settings row first, so positions and
 * sibling names stay consistent when two admins edit the same tree.
 */
@Service
public class TreeService {

    public static final List<String> STATES = List.of("DRAFT", "PUBLISHED", "HIDDEN", "ARCHIVED");

    public record AdminTree(UUID categoryId, List<Level> levels, List<Node> nodes) {
    }

    public record CreateInput(UUID parentId, String title, String slug, String description, String externalId) {
    }

    public record UpdateInput(int version, String title, String slug, String description, String externalId,
                              String state, Boolean freeOverride) {
    }

    private final JdbcClient jdbc;
    private final DocumentService documents;
    private final AuditLog audit;

    public TreeService(JdbcClient jdbc, AuditLog audit, DocumentService documents) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.documents = documents;
    }

    public AdminTree tree(UUID categoryId) {
        requireSettings(categoryId, false);
        return new AdminTree(categoryId, LearningSettingsService.levelsOf(jdbc, categoryId), nodesOf(categoryId));
    }

    @Transactional
    public Node create(UUID categoryId, CreateInput in, UUID actor) {
        requireSettings(categoryId, true);
        List<Level> levels = levelsOrConflict(categoryId);
        Level level;
        if (in.parentId() == null) {
            level = levels.getFirst();
        } else {
            if (!categoryOf(in.parentId()).equals(categoryId)) {
                throw new ApiException(ProblemCode.NOT_FOUND, "The parent item isn't in this category.");
            }
            Node parent = node(in.parentId());
            if (parent.depth() + 1 >= levels.size()) {
                Level deepest = levels.getLast();
                throw new ApiException(ProblemCode.VALIDATION_FAILED, "A " + deepest.name().toLowerCase()
                        + " is the deepest level, so it can't contain other items.");
            }
            level = levels.get(parent.depth() + 1);
        }
        String slug = slugFor(categoryId, in.parentId(), in.slug(), in.title(), null);
        String externalId = blankToNull(in.externalId());
        checkExternalId(categoryId, externalId, null);
        int position = jdbc.sql("SELECT count(*) FROM learning_node WHERE category_id = :c AND parent_id IS NOT DISTINCT FROM :p")
                .param("c", categoryId).param("p", in.parentId()).query(Integer.class).single();
        UUID id = UuidV7.generate();
        jdbc.sql("""
                INSERT INTO learning_node (id, category_id, type_id, parent_id, title, slug, description, position,
                                           external_id, created_by, updated_by)
                VALUES (:id, :c, :type, :parent, :title, :slug, :description, :position, :external, :actor, :actor)""")
                .param("id", id).param("c", categoryId).param("type", level.id()).param("parent", in.parentId())
                .param("title", in.title().strip()).param("slug", slug).param("description", blankToNull(in.description()))
                .param("position", position).param("external", externalId).param("actor", actor).update();
        audit.record(actor, "LESSON_NODE_CREATED", "LESSON_NODE", id, Map.of("title", in.title().strip(),
                "level", level.key()));
        return node(id);
    }

    @Transactional
    public Node update(UUID nodeId, UpdateInput in, UUID actor) {
        UUID categoryId = categoryOf(nodeId);
        requireSettings(categoryId, true);
        Node current = node(nodeId);
        if (current.version() != in.version()) {
            throw new ApiException(ProblemCode.CONFLICT, "Someone else changed this item. Reload to see their changes.");
        }
        if (!STATES.contains(in.state())) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "Unknown state " + in.state() + ".");
        }
        List<Level> levels = levelsOrConflict(categoryId);
        Level level = typeOf(levels, current.depth());
        if (in.freeOverride() != null && !level.holdsDisplaySettings()) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "Only a " + chapterName(levels)
                    + " can be marked free or paid.");
        }
        if ("PUBLISHED".equals(in.state()) && !current.published() && current.parentId() != null
                && !node(current.parentId()).published()) {
            throw new ApiException(ProblemCode.CONFLICT, "Publish the " + typeOf(levels, current.depth() - 1).name()
                    .toLowerCase() + " this item is in first.");
        }
        String slug = slugFor(categoryId, current.parentId(), in.slug(), in.title(), current);
        String externalId = blankToNull(in.externalId());
        checkExternalId(categoryId, externalId, nodeId);
        jdbc.sql("""
                UPDATE learning_node
                   SET title = :title, slug = :slug, description = :description, external_id = :external,
                       state = :state, free_override = :free, updated_by = :actor, updated_at = now(),
                       version = version + 1
                 WHERE id = :id""")
                .param("id", nodeId).param("title", in.title().strip()).param("slug", slug)
                .param("description", blankToNull(in.description())).param("external", externalId)
                .param("state", in.state()).param("free", in.freeOverride()).param("actor", actor).update();
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("title", in.title().strip());
        summary.put("state", in.state());
        summary.put("freeOverride", in.freeOverride());
        audit.record(actor, "LESSON_NODE_UPDATED", "LESSON_NODE", nodeId, summary);
        return node(nodeId);
    }

    /**
     * Moves an item to {@code position} (0-based, clamped) under {@code parentId}, which must be on the level above
     * it (null for the top level). Both sibling lists are renumbered.
     */
    @Transactional
    public Node move(UUID nodeId, UUID parentId, int position, UUID actor) {
        UUID categoryId = categoryOf(nodeId);
        requireSettings(categoryId, true);
        Node node = node(nodeId);
        if (parentId == null) {
            if (node.depth() != 0) {
                throw new ApiException(ProblemCode.VALIDATION_FAILED, "Only top-level items can go at the top.");
            }
        } else {
            Node parent = node(parentId);
            if (!categoryOf(parentId).equals(categoryId) || parent.depth() != node.depth() - 1) {
                throw new ApiException(ProblemCode.VALIDATION_FAILED,
                        "An item can only move under an item of the level directly above it.");
            }
        }
        boolean sameParent = Objects.equals(node.parentId(), parentId);
        if (!sameParent && siblingSlugTaken(categoryId, parentId, node.slug(), nodeId)) {
            throw new ApiException(ProblemCode.SLUG_TAKEN, "An item with the web name “" + node.slug()
                    + "” is already there. Rename one of them first.");
        }
        List<UUID> target = siblings(categoryId, parentId);
        target.remove(nodeId);
        target.add(Math.max(0, Math.min(position, target.size())), nodeId);
        if (!sameParent) {
            jdbc.sql("UPDATE learning_node SET parent_id = :p, updated_by = :actor, updated_at = now(), version = version + 1"
                            + " WHERE id = :id")
                    .param("p", parentId).param("actor", actor).param("id", nodeId).update();
            List<UUID> old = siblings(categoryId, node.parentId());
            renumber(old);
        }
        renumber(target);
        audit.record(actor, "LESSON_NODE_MOVED", "LESSON_NODE", nodeId, Map.of("position", position,
                "parentChanged", !sameParent));
        return node(nodeId);
    }

    /** A part of a subject, such as AS Level, and the chapters that go in it, in order. */
    public record Part(String title, List<UUID> chapterIds) {
    }

    public record SubjectParts(UUID subjectId, List<Part> parts) {
    }

    /**
     * Puts a level such as "Level" (AS Level, A Level) between the subjects and their chapters. Nothing is made again:
     * every item keeps its id, web address, lessons and state, so links, saved pages and progress stay. The input must
     * place every chapter of every subject exactly once, which also refuses a list made before someone else's change.
     */
    @Transactional
    public AdminTree divideSubjects(UUID categoryId, String levelName, String levelPlural, List<SubjectParts> input,
                                    UUID actor) {
        requireSettings(categoryId, true);
        List<Level> levels = levelsOrConflict(categoryId);
        int chapterDepth = levels.stream().filter(Level::holdsDisplaySettings).mapToInt(Level::depth).findFirst()
                .orElse(levels.size() - 1);
        if (chapterDepth == 0) {
            throw new ApiException(ProblemCode.CONFLICT, "The chapters are at the top, so there is no subject to divide.");
        }
        if (levels.stream().anyMatch(Level::dividesParent)) {
            throw new ApiException(ProblemCode.CONFLICT, "The subjects are already divided. Add or move items in the tree.");
        }
        if (levels.size() >= LearningSettingsService.MAX_LEVELS) {
            throw new ApiException(ProblemCode.CONFLICT, "This category already has as many levels as it can.");
        }
        List<Node> nodes = nodesOf(categoryId);
        Map<UUID, List<UUID>> chapters = new LinkedHashMap<>();
        Map<UUID, Node> subjects = new LinkedHashMap<>();
        for (Node n : nodes) {
            if (n.depth() == chapterDepth - 1) {
                subjects.put(n.id(), n);
                chapters.put(n.id(), new ArrayList<>());
            } else if (n.depth() == chapterDepth) {
                chapters.get(n.parentId()).add(n.id());
            }
        }
        java.util.Set<UUID> given = new java.util.HashSet<>();
        for (SubjectParts s : input) {
            List<UUID> placed = s.parts().stream().flatMap(p -> p.chapterIds().stream()).toList();
            List<UUID> own = chapters.get(s.subjectId());
            if (own == null || !given.add(s.subjectId()) || placed.size() != own.size()
                    || !new java.util.HashSet<>(placed).equals(new java.util.HashSet<>(own))) {
                throw new ApiException(ProblemCode.CONFLICT, "The chapters have changed. Reload and choose again.");
            }
        }
        if (!given.equals(subjects.keySet())) {
            throw new ApiException(ProblemCode.CONFLICT, "The subjects have changed. Reload and choose again.");
        }

        String base = Slugs.from(levelName);
        String key = base.length() > 40 ? "part" : base;
        for (int i = 2; hasKey(levels, key); i++) {
            key = "part-" + i;
        }
        // the deepest level first, so no two levels are ever at the same depth
        for (int i = levels.size() - 1; i >= chapterDepth; i--) {
            jdbc.sql("UPDATE node_type SET depth = depth + 1, updated_at = now() WHERE id = :id")
                    .param("id", levels.get(i).id()).update();
        }
        UUID typeId = UuidV7.generate();
        jdbc.sql("""
                INSERT INTO node_type (id, category_id, depth, parent_type_id, key, name, plural_name, divides_parent)
                VALUES (:id, :c, :depth, :parent, :key, :name, :plural, true)""")
                .param("id", typeId).param("c", categoryId).param("depth", chapterDepth)
                .param("parent", levels.get(chapterDepth - 1).id()).param("key", key).param("name", levelName.strip())
                .param("plural", levelPlural.strip()).update();
        jdbc.sql("UPDATE node_type SET parent_type_id = :new WHERE id = :id").param("new", typeId)
                .param("id", levels.get(chapterDepth).id()).update();
        for (SubjectParts s : input) {
            int position = 0;
            for (Part p : s.parts()) {
                UUID id = UuidV7.generate();
                // as visible as its subject, so no chapter disappears
                jdbc.sql("""
                        INSERT INTO learning_node (id, category_id, type_id, parent_id, title, slug, position, state,
                                                   created_by, updated_by)
                        VALUES (:id, :c, :type, :parent, :title, :slug, :position, :state, :actor, :actor)""")
                        .param("id", id).param("c", categoryId).param("type", typeId).param("parent", s.subjectId())
                        .param("title", p.title().strip())
                        .param("slug", freeSlug(categoryId, s.subjectId(), Slugs.from(p.title())))
                        .param("position", position++).param("state", subjects.get(s.subjectId()).state())
                        .param("actor", actor).update();
                List<UUID> ids = p.chapterIds();
                for (int i = 0; i < ids.size(); i++) {
                    jdbc.sql("UPDATE learning_node SET parent_id = :p, position = :pos, updated_by = :actor,"
                                    + " updated_at = now(), version = version + 1 WHERE id = :id")
                            .param("p", id).param("pos", i).param("actor", actor).param("id", ids.get(i)).update();
                }
            }
        }
        audit.record(actor, "LESSON_SUBJECTS_DIVIDED", "CATEGORY", categoryId, Map.of("level", levelName.strip(),
                "parts", input.stream().mapToInt(s -> s.parts().size()).sum()));
        return tree(categoryId);
    }

    private static boolean hasKey(List<Level> levels, String key) {
        return levels.stream().anyMatch(l -> l.key().equals(key));
    }

    /** Deletes an item with no children that isn't published. */
    @Transactional
    public void delete(UUID nodeId, UUID actor) {
        UUID categoryId = categoryOf(nodeId);
        requireSettings(categoryId, true);
        Node node = node(nodeId);
        if (node.published()) {
            throw new ApiException(ProblemCode.CONFLICT, "Unpublish this item before deleting it.");
        }
        int children = jdbc.sql("SELECT count(*) FROM learning_node WHERE parent_id = :id").param("id", nodeId)
                .query(Integer.class).single();
        if (children > 0) {
            throw new ApiException(ProblemCode.CONFLICT, "Delete or move the items inside it first.");
        }
        if (documents.lockedVersionsUnderNode(nodeId) > 0) {
            throw new ApiException(ProblemCode.CONFLICT, "This item has lessons that were reviewed or published. "
                    + "Hide or archive it instead.");
        }
        jdbc.sql("DELETE FROM learning_node WHERE id = :id").param("id", nodeId).update();
        renumber(siblings(categoryId, node.parentId()));
        audit.record(actor, "LESSON_NODE_DELETED", "LESSON_NODE", nodeId, Map.of("title", node.title()));
    }

    /**
     * One item to import: a chapter (no parent id) or an item under an earlier one, matched by canonical id. A
     * {@code nodeId} names an existing item without an id (made by hand) that takes this one, instead of a new item.
     */
    public record ImportItem(String externalId, String parentExternalId, String title, String description, UUID nodeId) {

        public ImportItem(String externalId, String parentExternalId, String title) {
            this(externalId, parentExternalId, title, null, null);
        }
    }

    public record Imported(int created, int retitled, int unchanged, int linked) {
    }

    /**
     * Creates or retitles items from a knowledge package or a syllabus (ADR-022 §2), matched by canonical id: an
     * existing item keeps its place, state and children, and takes the new title unless {@code keepTitles}. Items
     * without a parent id are chapters and go on the chapter level, under {@code parentNodeId} when that level isn't
     * the top one; the others go under the item with their parent id. An item can instead name an existing item
     * without an id ({@code nodeId}) in the place it would go, which then takes the id. A description is set on new
     * items and on items that have none. New items are drafts, added last. All or nothing.
     */
    @Transactional
    public Imported importTree(UUID categoryId, UUID parentNodeId, List<ImportItem> items, UUID actor) {
        return importTree(categoryId, parentNodeId, items, false, actor);
    }

    @Transactional
    public Imported importTree(UUID categoryId, UUID parentNodeId, List<ImportItem> items, boolean keepTitles,
                               UUID actor) {
        requireSettings(categoryId, true);
        List<Level> levels = levelsOrConflict(categoryId);
        int chapterDepth = levels.stream().filter(Level::holdsDisplaySettings).mapToInt(Level::depth).findFirst()
                .orElse(levels.size() - 1);
        Node base = null;
        if (chapterDepth > 0) {
            if (parentNodeId == null) {
                throw new ApiException(ProblemCode.VALIDATION_FAILED, "Choose the " + levels.get(chapterDepth - 1).name()
                        .toLowerCase() + " the " + levels.get(chapterDepth).pluralName().toLowerCase() + " go in.");
            }
            if (!categoryOf(parentNodeId).equals(categoryId)) {
                throw new ApiException(ProblemCode.NOT_FOUND, "That item isn't in this category.");
            }
            base = node(parentNodeId);
            if (base.depth() != chapterDepth - 1) {
                throw new ApiException(ProblemCode.VALIDATION_FAILED, "The " + levels.get(chapterDepth).pluralName()
                        .toLowerCase() + " go in a " + levels.get(chapterDepth - 1).name().toLowerCase() + ".");
            }
        }
        java.util.Map<String, Node> byExternal = new java.util.HashMap<>();
        java.util.Map<UUID, Node> byId = new java.util.HashMap<>();
        for (Node n : nodesOf(categoryId)) {
            byId.put(n.id(), n);
            if (n.externalId() != null) {
                byExternal.put(n.externalId(), n);
            }
        }
        int created = 0;
        int retitled = 0;
        int unchanged = 0;
        int linked = 0;
        java.util.Set<UUID> claimed = new java.util.HashSet<>();
        for (ImportItem item : items) {
            String externalId = blankToNull(item.externalId());
            String title = blankToNull(item.title());
            String description = blankToNull(item.description());
            if (externalId == null || title == null || title.length() > 200 || externalId.length() > 60) {
                throw new ApiException(ProblemCode.VALIDATION_FAILED, "Every item needs an id (at most 60 characters) and a"
                        + " title (at most 200).");
            }
            if (description != null && description.length() > 2000) {
                throw new ApiException(ProblemCode.VALIDATION_FAILED, "“" + externalId + "”: a description is at most"
                        + " 2000 characters.");
            }
            // where the item belongs: a chapter under the chosen parent (checked above to sit just above the chapter
            // level), or at the top when the chapter level is the top one; anything else under its parent item
            Node parent;
            int depth;
            if (item.parentExternalId() == null || item.parentExternalId().isBlank()) {
                parent = base;
                depth = chapterDepth;
            } else {
                parent = byExternal.get(item.parentExternalId().strip());
                if (parent == null) {
                    throw new ApiException(ProblemCode.VALIDATION_FAILED, "“" + externalId + "” names a parent “"
                            + item.parentExternalId() + "” that isn't in the tree or earlier in the list.");
                }
                depth = parent.depth() + 1;
            }
            UUID parentId = parent == null ? null : parent.id();

            Node existing = byExternal.get(externalId);
            if (existing == null && item.nodeId() != null) {
                Node hand = byId.get(item.nodeId());
                if (hand == null) {
                    throw new ApiException(ProblemCode.VALIDATION_FAILED, "“" + externalId + "” names an item that"
                            + " isn't in this category.");
                }
                if (hand.externalId() != null || !claimed.add(hand.id())) {
                    throw new ApiException(ProblemCode.CONFLICT, "“" + hand.title() + "” already has an id.");
                }
                if (hand.depth() != depth || !java.util.Objects.equals(hand.parentId(), parentId)) {
                    throw new ApiException(ProblemCode.VALIDATION_FAILED, "“" + hand.title() + "” isn't where “"
                            + externalId + "” goes, so it can't take its id.");
                }
                jdbc.sql("UPDATE learning_node SET external_id = :e, updated_by = :a, updated_at = now(),"
                                + " version = version + 1 WHERE id = :id")
                        .param("e", externalId).param("a", actor).param("id", hand.id()).update();
                existing = node(hand.id());
                byExternal.put(externalId, existing);
                linked++;
            }
            if (existing != null) {
                boolean changed = false;
                if (!keepTitles && !existing.title().equals(title)) {
                    jdbc.sql("UPDATE learning_node SET title = :t, updated_by = :a, updated_at = now(), version = version + 1"
                                    + " WHERE id = :id")
                            .param("t", title).param("a", actor).param("id", existing.id()).update();
                    retitled++;
                    changed = true;
                }
                if (description != null && existing.description() == null) {
                    jdbc.sql("UPDATE learning_node SET description = :d, updated_by = :a, updated_at = now(),"
                                    + " version = version + 1 WHERE id = :id AND description IS NULL")
                            .param("d", description).param("a", actor).param("id", existing.id()).update();
                }
                if (!changed && item.nodeId() == null) {
                    unchanged++;
                }
                continue;
            }
            if (depth >= levels.size()) {
                throw new ApiException(ProblemCode.VALIDATION_FAILED, "“" + externalId + "” would be below the deepest"
                        + " level (" + levels.getLast().name() + ").");
            }
            String slug = slugFor(categoryId, parentId, null, title, null);
            int position = jdbc.sql("SELECT count(*) FROM learning_node WHERE category_id = :c"
                            + " AND parent_id IS NOT DISTINCT FROM :p")
                    .param("c", categoryId).param("p", parentId).query(Integer.class).single();
            UUID id = UuidV7.generate();
            jdbc.sql("""
                    INSERT INTO learning_node (id, category_id, type_id, parent_id, title, slug, description, position,
                                               external_id, created_by, updated_by)
                    VALUES (:id, :c, :type, :parent, :title, :slug, :description, :position, :external, :actor, :actor)""")
                    .param("id", id).param("c", categoryId).param("type", levels.get(depth).id()).param("parent", parentId)
                    .param("title", title).param("slug", slug).param("description", description)
                    .param("position", position).param("external", externalId).param("actor", actor).update();
            Node made = node(id);
            byExternal.put(externalId, made);
            byId.put(id, made);
            created++;
        }
        audit.record(actor, "LESSON_TREE_IMPORTED", "CATEGORY", categoryId, java.util.Map.of("created", created,
                "retitled", retitled, "unchanged", unchanged, "linked", linked));
        return new Imported(created, retitled, unchanged, linked);
    }

    /** All nodes of a category with their depth, parents before children, siblings in order. */
    public List<Node> nodesOf(UUID categoryId) {
        return jdbc.sql(SELECT_NODE + " WHERE n.category_id = :c ORDER BY t.depth, n.parent_id NULLS FIRST, n.position")
                .param("c", categoryId).query(TreeService::nodeRow).list();
    }

    public Optional<Node> find(UUID nodeId) {
        return jdbc.sql(SELECT_NODE + " WHERE n.id = :id").param("id", nodeId).query(TreeService::nodeRow).optional();
    }

    private Node node(UUID nodeId) {
        return find(nodeId).orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "Item not found."));
    }

    private UUID categoryOf(UUID nodeId) {
        return jdbc.sql("SELECT category_id FROM learning_node WHERE id = :id").param("id", nodeId).query(UUID.class)
                .optional().orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "Item not found."));
    }

    private void requireSettings(UUID categoryId, boolean lock) {
        boolean exists = jdbc.sql("SELECT category_id FROM category_learning WHERE category_id = :c"
                        + (lock ? " FOR UPDATE" : ""))
                .param("c", categoryId).query(UUID.class).optional().isPresent();
        if (!exists) {
            throw new ApiException(ProblemCode.NOT_FOUND, "Learning isn't set up for this category yet.");
        }
    }

    private List<Level> levelsOrConflict(UUID categoryId) {
        List<Level> levels = LearningSettingsService.levelsOf(jdbc, categoryId);
        if (levels.isEmpty()) {
            throw new ApiException(ProblemCode.CONFLICT, "Set up the category's levels first (for example Subject, "
                    + "Chapter, Subtopic).");
        }
        return levels;
    }

    private static Level typeOf(List<Level> levels, int depth) {
        return levels.get(depth);
    }

    private static String chapterName(List<Level> levels) {
        return levels.stream().filter(Level::holdsDisplaySettings).map(l -> l.name().toLowerCase()).findFirst()
                .orElse("chapter");
    }

    /** The slug to store: the one given (checked), the current one when unchanged, or one made from the title. */
    private String slugFor(UUID categoryId, UUID parentId, String requested, String title, Node current) {
        String wanted = blankToNull(requested);
        if (wanted != null) {
            if (!Slugs.valid(wanted)) {
                throw new ApiException(ProblemCode.VALIDATION_FAILED,
                        "The web name may only use lower-case letters, digits and single hyphens (at most 80).");
            }
            if (siblingSlugTaken(categoryId, parentId, wanted, current == null ? null : current.id())) {
                throw new ApiException(ProblemCode.SLUG_TAKEN, "Another item here already uses the web name “"
                        + wanted + "”.");
            }
            return wanted;
        }
        if (current != null) {
            return current.slug();
        }
        return freeSlug(categoryId, parentId, Slugs.from(title));
    }

    private String freeSlug(UUID categoryId, UUID parentId, String base) {
        String slug = base;
        for (int n = 2; siblingSlugTaken(categoryId, parentId, slug, null); n++) {
            slug = Slugs.numbered(base, n);
        }
        return slug;
    }

    private boolean siblingSlugTaken(UUID categoryId, UUID parentId, String slug, UUID except) {
        return jdbc.sql("""
                        SELECT count(*) FROM learning_node
                         WHERE category_id = :c AND parent_id IS NOT DISTINCT FROM :p AND slug = :s
                           AND id IS DISTINCT FROM :except""")
                .param("c", categoryId).param("p", parentId).param("s", slug).param("except", except)
                .query(Integer.class).single() > 0;
    }

    private void checkExternalId(UUID categoryId, String externalId, UUID except) {
        if (externalId == null) {
            return;
        }
        boolean taken = jdbc.sql("""
                        SELECT count(*) FROM learning_node
                         WHERE category_id = :c AND external_id = :e AND id IS DISTINCT FROM :except""")
                .param("c", categoryId).param("e", externalId).param("except", except).query(Integer.class).single() > 0;
        if (taken) {
            throw new ApiException(ProblemCode.CONFLICT, "Another item in this category already has the id “"
                    + externalId + "”.");
        }
    }

    private List<UUID> siblings(UUID categoryId, UUID parentId) {
        return new ArrayList<>(jdbc.sql("""
                        SELECT id FROM learning_node WHERE category_id = :c AND parent_id IS NOT DISTINCT FROM :p
                         ORDER BY position, created_at""")
                .param("c", categoryId).param("p", parentId).query(UUID.class).list());
    }

    private void renumber(List<UUID> ids) {
        for (int i = 0; i < ids.size(); i++) {
            jdbc.sql("UPDATE learning_node SET position = :pos WHERE id = :id AND position <> :pos")
                    .param("pos", i).param("id", ids.get(i)).update();
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    private static final String SELECT_NODE = """
            SELECT n.id, n.parent_id, n.type_id, t.depth, n.title, n.slug, n.description, n.position, n.external_id,
                   n.state, n.free_override, n.version
              FROM learning_node n JOIN node_type t ON t.id = n.type_id""";

    private static Node nodeRow(ResultSet rs, int i) throws SQLException {
        return new Node(rs.getObject("id", UUID.class), rs.getObject("parent_id", UUID.class),
                rs.getObject("type_id", UUID.class), rs.getInt("depth"), rs.getString("title"), rs.getString("slug"),
                rs.getString("description"), rs.getInt("position"), rs.getString("external_id"), rs.getString("state"),
                (Boolean) rs.getObject("free_override"), rs.getInt("version"));
    }
}
