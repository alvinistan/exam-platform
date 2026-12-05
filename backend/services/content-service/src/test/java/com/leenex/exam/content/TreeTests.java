package com.leenex.exam.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;

/** Learning Phase 2: building a category's lesson tree. */
class TreeTests extends ContentTestSupport {

    @Test
    void itemsTakeTheLevelBelowTheirParent() throws Exception {
        UUID c = category("chapter", "subject", "chapter", "subtopic");
        UUID biology = node(c, null, "Biology");
        UUID cells = node(c, biology, "Cell structure");
        UUID micro = node(c, cells, "Microscope images and biological drawings");

        MockHttpServletResponse tree = getAs("/api/admin/lessons/categories/" + c + "/tree", ADMIN, 200);
        assertThat((List<Integer>) read(tree, "$.nodes[*].depth")).containsExactly(0, 1, 2);
        assertThat((List<String>) read(tree, "$.nodes[*].state")).containsOnly("DRAFT");
        assertThat((String) read(tree, "$.nodes[2].slug")).isEqualTo("microscope-images-and-biological-drawings");

        // a subtopic is the deepest level
        Map<String, Object> child = new HashMap<>();
        child.put("parentId", micro);
        child.put("title", "Too deep");
        call(post("/api/admin/lessons/categories/" + c + "/nodes"), ADMIN, child, 400);
        // a parent from another category is refused
        UUID other = category("unit", "grade", "unit");
        child.put("parentId", biology);
        call(post("/api/admin/lessons/categories/" + other + "/nodes"), ADMIN, child, 404);
    }

    @Test
    void nothingCanBeAddedBeforeTheLevelsExist() throws Exception {
        UUID c = UUID.randomUUID();
        CATALOG.add(c);
        call(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(
                "/api/admin/lessons/categories/" + c + "/settings"), ADMIN, Map.of("enabled", true, "freeChapterCount", 1,
                "defaultDisplayMode", "SCROLL", "defaultAccordionSingleOpen", false), 200);
        call(post("/api/admin/lessons/categories/" + c + "/nodes"), ADMIN, Map.of("title", "Biology"), 409);
    }

    @Test
    void webNamesAreUniqueAmongSiblings() throws Exception {
        UUID c = category("chapter", "subject", "chapter", "subtopic");
        UUID biology = node(c, null, "Biology");
        UUID first = node(c, biology, "Enzymes");
        UUID second = node(c, biology, "Enzymes");
        assertThat(slug(first)).isEqualTo("enzymes");
        assertThat(slug(second)).isEqualTo("enzymes-2");
        // the same web name is fine under another parent
        UUID chemistry = node(c, null, "Chemistry");
        assertThat(slug(node(c, chemistry, "Enzymes"))).isEqualTo("enzymes");
        // choosing a taken one is refused; an invalid one too
        update(second, Map.of("slug", "enzymes"), 409);
        update(second, Map.of("slug", "Enzymes!"), 400);
        update(second, Map.of("slug", "enzyme-kinetics"), 200);
        assertThat(slug(second)).isEqualTo("enzyme-kinetics");
    }

    @Test
    void canonicalIdsAreUniquePerCategory() throws Exception {
        UUID c = category("chapter", "subject", "chapter", "subtopic");
        UUID biology = node(c, null, "Biology");
        UUID c01 = node(c, biology, "Cell structure");
        UUID c02 = node(c, biology, "Biological molecules");
        update(c01, Map.of("externalId", "C01"), 200);
        update(c02, Map.of("externalId", "C01"), 409);
        // another category may use the same id
        UUID other = category("chapter", "subject", "chapter", "subtopic");
        update(node(other, null, "Biology"), Map.of("externalId", "C01"), 200);
    }

    @Test
    void publishingNeedsAPublishedParentAndFreeMarksOnlyChapters() throws Exception {
        UUID c = category("chapter", "subject", "chapter", "subtopic");
        UUID biology = node(c, null, "Biology");
        UUID cells = node(c, biology, "Cell structure");
        UUID micro = node(c, cells, "Microscopes");

        state(cells, "PUBLISHED", 409);
        state(biology, "PUBLISHED", 200);
        state(cells, "PUBLISHED", 200);
        state(micro, "PUBLISHED", 200);
        // hiding a parent is allowed; its children stay published but students can't reach them
        state(biology, "HIDDEN", 200);

        update(cells, Map.of("freeOverride", true), 200);
        update(biology, Map.of("freeOverride", false), 400);
        update(micro, Map.of("freeOverride", true), 400);
        update(cells, Map.of("state", "SOMETHING"), 400);
    }

    @Test
    void staleEditsAreRefused() throws Exception {
        UUID c = category("chapter", "subject", "chapter", "subtopic");
        UUID biology = node(c, null, "Biology");
        Map<String, Object> body = new HashMap<>(Map.of("version", 0, "title", "Biology 9700", "state", "DRAFT"));
        call(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/admin/lessons/nodes/" + biology),
                ADMIN, body, 200);
        call(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/admin/lessons/nodes/" + biology),
                ADMIN, body, 409);
    }

    @Test
    void reorderingAndMovingKeepPositionsTidy() throws Exception {
        UUID c = category("chapter", "subject", "chapter", "subtopic");
        UUID biology = node(c, null, "Biology");
        UUID chemistry = node(c, null, "Chemistry");
        UUID a = node(c, biology, "A");
        UUID b = node(c, biology, "B");
        UUID d = node(c, biology, "D");
        UUID x = node(c, chemistry, "X");

        call(post("/api/admin/lessons/nodes/" + d + "/move"), ADMIN, moveTo(biology, 0), 200);
        assertThat(children(biology)).containsExactly("D", "A", "B");
        // past the end means last
        call(post("/api/admin/lessons/nodes/" + d + "/move"), ADMIN, moveTo(biology, 99), 200);
        assertThat(children(biology)).containsExactly("A", "B", "D");

        // to another subject: both lists are renumbered
        call(post("/api/admin/lessons/nodes/" + a + "/move"), ADMIN, moveTo(chemistry, 0), 200);
        assertThat(children(biology)).containsExactly("B", "D");
        assertThat(children(chemistry)).containsExactly("A", "X");
        assertThat(jdbc.queryForList("SELECT position FROM learning_node WHERE parent_id = ? ORDER BY position",
                Integer.class, biology)).containsExactly(0, 1);

        // a chapter can't go to the top or under a chapter
        call(post("/api/admin/lessons/nodes/" + b + "/move"), ADMIN, moveTo(null, 0), 400);
        call(post("/api/admin/lessons/nodes/" + b + "/move"), ADMIN, moveTo(x, 0), 400);
        // a chapter with the same web name already in the target is refused
        UUID b2 = node(c, chemistry, "B");
        call(post("/api/admin/lessons/nodes/" + b2 + "/move"), ADMIN, moveTo(biology, 0), 409);
    }

    @Test
    void deletingNeedsAnEmptyUnpublishedItem() throws Exception {
        UUID c = category("chapter", "subject", "chapter", "subtopic");
        UUID biology = node(c, null, "Biology");
        UUID first = node(c, biology, "First");
        UUID second = node(c, biology, "Second");
        deleteAs("/api/admin/lessons/nodes/" + biology, ADMIN, 409);
        state(biology, "PUBLISHED", 200);
        state(first, "PUBLISHED", 200);
        deleteAs("/api/admin/lessons/nodes/" + first, ADMIN, 409);
        state(first, "DRAFT", 200);
        deleteAs("/api/admin/lessons/nodes/" + first, ADMIN, 204);
        assertThat(children(biology)).containsExactly("Second");
        assertThat(jdbc.queryForObject("SELECT position FROM learning_node WHERE id = ?", Integer.class, second)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_event WHERE action = 'LESSON_NODE_DELETED'",
                Integer.class)).isPositive();
    }

    private String slug(UUID id) {
        return jdbc.queryForObject("SELECT slug FROM learning_node WHERE id = ?", String.class, id);
    }

    private List<String> children(UUID parent) {
        return jdbc.queryForList("SELECT title FROM learning_node WHERE parent_id = ? ORDER BY position", String.class,
                parent);
    }

    private static Map<String, Object> moveTo(UUID parent, int position) {
        Map<String, Object> m = new HashMap<>();
        m.put("parentId", parent);
        m.put("position", position);
        return m;
    }
}
