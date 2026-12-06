package com.leenex.exam.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;

/** Learning Phase 3: chapters and subtopics from a knowledge package, matched by canonical id (ADR-022 §2). */
class TreeImportTests extends ContentTestSupport {

    private static final List<Map<String, String>> PACKAGE = List.of(
            item("C01", null, "Cell structure"),
            item("C02", null, "Biological molecules"),
            item("C01-S01", "C01", "Microscope images and biological drawings"),
            item("C01-S02", "C01", "Magnification, resolution and measurement"),
            item("C02-S01", "C02", "Food tests"));

    @Test
    void chaptersAndSubtopicsAreCreatedAsDraftsUnderTheChosenSubject() throws Exception {
        UUID c = category("chapter", "subject", "chapter", "subtopic");
        UUID biology = node(c, null, "Biology");
        node(c, biology, "Introduction"); // an item the admin made by hand stays first

        MockHttpServletResponse r = importTree(c, biology, PACKAGE, 200);
        assertThat((Integer) read(r, "$.created")).isEqualTo(5);
        assertThat(jdbc.queryForList("""
                SELECT n.external_id || '@' || t.depth || '#' || n.position || ':' || n.state FROM learning_node n
                  JOIN node_type t ON t.id = n.type_id WHERE n.external_id IS NOT NULL ORDER BY n.external_id""", String.class))
                .containsExactly("C01@1#1:DRAFT", "C01-S01@2#0:DRAFT", "C01-S02@2#1:DRAFT", "C02@1#2:DRAFT", "C02-S01@2#0:DRAFT");
        assertThat(jdbc.queryForObject("SELECT slug FROM learning_node WHERE external_id = 'C01-S02'", String.class))
                .isEqualTo("magnification-resolution-and-measurement");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_event WHERE action = 'LESSON_TREE_IMPORTED'", Integer.class))
                .isPositive();
    }

    @Test
    void importingAgainOnlyRetitlesAndKeepsTheAdminsWork() throws Exception {
        UUID c = category("chapter", "subject", "chapter", "subtopic");
        UUID biology = node(c, null, "Biology");
        importTree(c, biology, PACKAGE, 200);
        UUID c01 = jdbc.queryForObject("SELECT id FROM learning_node WHERE external_id = 'C01'", UUID.class);
        state(biology, "PUBLISHED", 200);
        state(c01, "PUBLISHED", 200);
        UUID extra = node(c, c01, "A subtopic the admin added");

        List<Map<String, String>> renamed = new ArrayList<>(PACKAGE);
        renamed.set(0, item("C01", null, "Cell structure and organelles"));
        MockHttpServletResponse again = importTree(c, biology, renamed, 200);
        assertThat((Integer) read(again, "$.created")).isZero();
        assertThat((Integer) read(again, "$.retitled")).isEqualTo(1);
        assertThat((Integer) read(again, "$.unchanged")).isEqualTo(4);
        assertThat(jdbc.queryForObject("SELECT title || ':' || state FROM learning_node WHERE id = ?", String.class, c01))
                .isEqualTo("Cell structure and organelles:PUBLISHED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM learning_node WHERE id = ?", Integer.class, extra)).isOne();
    }

    @Test
    void theParentMustBeOnTheLevelAboveTheChapters() throws Exception {
        UUID c = category("chapter", "subject", "chapter", "subtopic");
        UUID biology = node(c, null, "Biology");
        UUID chapter = node(c, biology, "A chapter");
        importTree(c, null, PACKAGE, 400);
        importTree(c, chapter, PACKAGE, 400);
        UUID other = category("chapter", "subject", "chapter", "subtopic");
        importTree(other, biology, PACKAGE, 404);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM learning_node WHERE external_id IS NOT NULL", Integer.class)).isZero();
    }

    @Test
    void whenChaptersAreTheTopLevelNoParentIsNeeded() throws Exception {
        UUID c = category("chapter", "chapter", "subtopic");
        importTree(c, null, PACKAGE, 200);
        assertThat(jdbc.queryForList("SELECT external_id FROM learning_node WHERE parent_id IS NULL ORDER BY position",
                String.class)).containsExactly("C01", "C02");
    }

    @Test
    void aBrokenListChangesNothing() throws Exception {
        UUID c = category("chapter", "subject", "chapter", "subtopic");
        UUID biology = node(c, null, "Biology");
        List<Map<String, String>> broken = new ArrayList<>(PACKAGE);
        broken.add(item("C09-S01", "C09", "Orphan"));
        MockHttpServletResponse r = importTree(c, biology, broken, 400);
        assertThat(r.getContentAsString()).contains("C09");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM learning_node WHERE external_id IS NOT NULL", Integer.class)).isZero();

        // a tree with no level for subtopics
        UUID school = category("unit", "grade", "unit");
        UUID grade = node(school, null, "Grade 10");
        importTree(school, grade, PACKAGE, 400);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM learning_node WHERE category_id = ?", Integer.class, school)).isOne();
    }

    private MockHttpServletResponse importTree(UUID categoryId, UUID parentNodeId, List<Map<String, String>> nodes,
                                               int expected) throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("parentNodeId", parentNodeId);
        body.put("nodes", nodes);
        return call(post("/api/admin/lessons/categories/" + categoryId + "/tree-import"), ADMIN, body, expected);
    }

    private static Map<String, String> item(String id, String parent, String title) {
        Map<String, String> m = new HashMap<>();
        m.put("externalId", id);
        m.put("parentExternalId", parent);
        m.put("title", title);
        return m;
    }
}
