package com.leenex.exam.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.JsonNode;

/** Learning Phase 4: topics inside each section of a subtopic (DESIGN §3.3). */
class TopicTests extends ContentTestSupport {

    @Test
    void topicsAreAddedEditedReorderedAndDeletedInsideASection() throws Exception {
        UUID c = category("chapter", "subject", "chapter", "subtopic");
        UUID chapter = node(c, node(c, null, "Biology"), "Cell structure");
        UUID subtopic = node(c, chapter, "Microscopes");
        String learn = sectionId(c, "learn");

        String core = topic(subtopic, learn, "Core Explanation", 201);
        String key = topic(subtopic, learn, "Key Concepts", 201);
        String worked = topic(subtopic, learn, "Worked Example", 201);
        topic(subtopic, sectionId(c, "exam-practice"), "Structured questions", 201);

        JsonNode view = view(subtopic);
        JsonNode first = view.get("sections").get(0);
        assertThat(first.get("section").get("key").asString()).isEqualTo("learn");
        assertThat(titles(first)).containsExactly("Core Explanation", "Key Concepts", "Worked Example");
        assertThat(view.get("sections")).hasSize(9); // every section is listed, even empty ones

        // move Worked Example to the top
        call(post("/api/admin/lessons/topics/" + worked + "/move"), ADMIN, Map.of("position", 0), 200);
        assertThat(titles(view(subtopic).get("sections").get(0))).containsExactly("Worked Example", "Core Explanation",
                "Key Concepts");

        Map<String, Object> edit = new HashMap<>(Map.of("title", "Key ideas", "description", "The three main ideas.",
                "studentVisible", false, "version", 0));
        MockHttpServletResponse updated = call(put("/api/admin/lessons/topics/" + key), ADMIN, edit, 200);
        assertThat(this.<Boolean>read(updated, "$.studentVisible")).isFalse();
        call(put("/api/admin/lessons/topics/" + key), ADMIN, edit, 409); // stale
        edit.put("version", 1);
        edit.put("sectionId", sectionId(c, "exam-practice"));
        call(put("/api/admin/lessons/topics/" + key), ADMIN, edit, 400); // topics stay in their section

        deleteAs("/api/admin/lessons/topics/" + core, ADMIN, 204);
        assertThat(jdbc.queryForList("SELECT position FROM section_topic WHERE section_id = ?::uuid ORDER BY position",
                Integer.class, learn)).containsExactly(0, 1);
        deleteAs("/api/admin/lessons/topics/" + core, ADMIN, 404);

        // a section with topics can't be deleted; turning it off is the way
        deleteAs("/api/admin/lessons/sections/" + learn, ADMIN, 409);
        // deleting the subtopic takes its topics with it
        deleteAs("/api/admin/lessons/nodes/" + subtopic, ADMIN, 204);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM section_topic", Integer.class)).isZero();
    }

    @Test
    void onlyTheDeepestLevelHoldsTopicsAndOnlyFromItsOwnCategory() throws Exception {
        UUID c = category("chapter", "subject", "chapter", "subtopic");
        UUID chapter = node(c, node(c, null, "Biology"), "Cell structure");
        UUID subtopic = node(c, chapter, "Microscopes");
        topic(chapter, sectionId(c, "learn"), "Overview", 400);
        getAs("/api/admin/lessons/nodes/" + chapter + "/topics", ADMIN, 400);
        UUID other = category("chapter", "subject", "chapter", "subtopic");
        topic(subtopic, sectionId(other, "learn"), "Overview", 400);
        topic(subtopic, null, "Overview", 400);
        topic(subtopic, sectionId(c, "learn"), "  ", 400);
        topic(UUID.randomUUID(), sectionId(c, "learn"), "Overview", 404);
        getAs("/api/admin/lessons/nodes/" + subtopic + "/topics", STUDENT, 403);

        // sections turned off for the item still show, marked off, so their topics can be managed
        String calc = sectionId(c, "calculation-master");
        call(put("/api/admin/lessons/nodes/" + chapter + "/section-overrides"), ADMIN,
                Map.of("overrides", List.of(Map.of("sectionId", calc, "enabled", false))), 200);
        JsonNode calcView = null;
        for (JsonNode s : view(subtopic).get("sections")) {
            if (s.get("section").get("key").asString().equals("calculation-master")) {
                calcView = s;
            }
        }
        assertThat(calcView).isNotNull();
        assertThat(calcView.get("section").get("effective").get("enabled").asBoolean()).isFalse();
        topic(subtopic, calc, "Magnification calculations", 201);
    }

    @Test
    void topicsCopyToOtherSubtopicsWithoutDuplicates() throws Exception {
        UUID c = category("chapter", "subject", "chapter", "subtopic");
        UUID chapter = node(c, node(c, null, "Biology"), "Cell structure");
        UUID first = node(c, chapter, "Microscopes");
        UUID second = node(c, chapter, "Cell organelles");
        UUID third = node(c, chapter, "Prokaryotes");
        String learn = sectionId(c, "learn");
        String recall = sectionId(c, "active-recall");
        topic(first, learn, "Core Explanation", 201);
        topic(first, learn, "Key Concepts", 201);
        topic(first, recall, "Quick questions", 201);
        topic(second, learn, "key concepts", 201); // already there, in another case
        topic(second, learn, "Diagrams", 201);

        MockHttpServletResponse r = copy(first, List.of(second, third, first), 200);
        assertThat(this.<Integer>read(r, "$.items")).isEqualTo(2);
        assertThat(this.<Integer>read(r, "$.created")).isEqualTo(5);
        assertThat(this.<Integer>read(r, "$.skipped")).isEqualTo(1);
        assertThat(titles(view(second).get("sections").get(0))).containsExactly("key concepts", "Diagrams",
                "Core Explanation");
        assertThat(titles(view(third).get("sections").get(0))).containsExactly("Core Explanation", "Key Concepts");

        // copying again adds nothing
        MockHttpServletResponse again = copy(first, List.of(second, third), 200);
        assertThat(this.<Integer>read(again, "$.created")).isZero();

        copy(first, List.of(chapter), 400);
        copy(first, List.of(first), 400);
        UUID other = category("chapter", "subject", "chapter", "subtopic");
        UUID foreign = node(other, node(other, node(other, null, "Biology"), "Cells"), "Membranes");
        copy(first, List.of(foreign), 400);
    }

    // ---- helpers

    private String sectionId(UUID categoryId, String key) {
        return jdbc.queryForObject("SELECT id::text FROM section_definition WHERE category_id = ? AND key = ?",
                String.class, categoryId, key);
    }

    private String topic(UUID nodeId, String sectionId, String title, int expected) throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("sectionId", sectionId);
        body.put("title", title);
        MockHttpServletResponse r = call(post("/api/admin/lessons/nodes/" + nodeId + "/topics"), ADMIN, body, expected);
        return expected == 201 ? read(r, "$.id") : null;
    }

    private MockHttpServletResponse copy(UUID source, List<UUID> targets, int expected) throws Exception {
        return call(post("/api/admin/lessons/nodes/" + source + "/topics/copy"), ADMIN, Map.of("targetIds", targets),
                expected);
    }

    private JsonNode view(UUID nodeId) throws Exception {
        return json.readTree(getAs("/api/admin/lessons/nodes/" + nodeId + "/topics", ADMIN, 200).getContentAsString());
    }

    private static List<String> titles(JsonNode section) {
        List<String> titles = new java.util.ArrayList<>();
        section.get("topics").forEach(t -> titles.add(t.get("title").asString()));
        return titles;
    }
}
