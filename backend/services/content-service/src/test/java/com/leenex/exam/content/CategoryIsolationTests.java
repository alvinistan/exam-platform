package com.leenex.exam.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import tools.jackson.databind.JsonNode;

/**
 * Learning Phase 12 (DESIGN §10, "Multi-category"): a second category with its own levels and sections runs beside
 * the Cambridge-style one, and nothing of either reaches the other — sections, topics, media, review, student pages,
 * saved lessons and purging.
 */
class CategoryIsolationTests extends ContentTestSupport {

    /** Cambridge-style: Subject › Chapter › Subtopic, the default sections. */
    record Cambridge(UUID id, UUID page, String learn, String topic) {
    }

    /** IELTS-style: Module › Lesson, with its own Reading section. */
    record Ielts(UUID id, UUID module, UUID page, String reading, String topic) {
    }

    private Cambridge cambridge() throws Exception {
        UUID c = category("chapter", "subject", "chapter", "subtopic");
        UUID biology = node(c, null, "Biology");
        UUID cells = node(c, biology, "Cell structure");
        UUID page = node(c, cells, "Microscopes");
        for (UUID n : List.of(biology, cells, page)) {
            state(n, "PUBLISHED", 200);
        }
        String learn = sectionId(c, "learn");
        return new Cambridge(c, page, learn, topic(page, learn, "Core Explanation"));
    }

    private Ielts ielts() throws Exception {
        UUID c = category("module", "module", "lesson");
        Map<String, Object> reading = new HashMap<>();
        reading.put("key", "reading");
        reading.put("name", "Reading");
        reading.put("contentTypes", List.of("heading", "paragraph"));
        call(post("/api/admin/lessons/categories/" + c + "/sections"), ADMIN, reading, 201);
        UUID module = node(c, null, "Academic reading");
        UUID page = node(c, module, "Skimming for gist");
        for (UUID n : List.of(module, page)) {
            state(n, "PUBLISHED", 200);
        }
        String readingId = sectionId(c, "reading");
        return new Ielts(c, module, page, readingId, topic(page, readingId, "Skim the first paragraph"));
    }

    private String sectionId(UUID category, String key) {
        return jdbc.queryForObject("SELECT id::text FROM section_definition WHERE category_id = ? AND key = ?",
                String.class, category, key);
    }

    private String topic(UUID node, String section, String title) throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("sectionId", section);
        body.put("title", title);
        return read(call(post("/api/admin/lessons/nodes/" + node + "/topics"), ADMIN, body, 201), "$.id");
    }

    private JsonNode tree(MockHttpServletResponse r) throws Exception {
        return json.readTree(r.getContentAsString());
    }

    private static Map<String, Object> doc(Object... blocks) {
        return Map.of("type", "doc", "content", List.of(blocks));
    }

    private static Map<String, Object> paragraph(String text) {
        return Map.of("type", "paragraph", "content", List.of(Map.of("type", "text", "text", text)));
    }

    /** Writes, reviews and publishes a lesson; returns the document id. */
    private String publish(String topicId, String text) throws Exception {
        JsonNode opened = tree(call(post("/api/admin/lessons/topics/" + topicId + "/draft"), ADMIN, null, 201));
        String documentId = opened.get("document").get("id").asString();
        call(put("/api/admin/lessons/documents/" + documentId + "/draft").header("If-Match", "\"0\""), ADMIN,
                Map.of("body", doc(paragraph(text))), 200);
        call(post("/api/admin/lessons/documents/" + documentId + "/submit").header("If-Match", "\"1\""), ADMIN, null, 200);
        call(post("/api/review/lessons/documents/" + documentId + "/versions/1/approve"), ADMIN, null, 200);
        call(post("/api/admin/lessons/documents/" + documentId + "/versions/1/publish"), ADMIN, null, 200);
        return documentId;
    }

    private String image(UUID category) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB), "png", out);
        return read(call(multipart("/api/admin/lessons/categories/" + category + "/media")
                .file(new MockMultipartFile("file", "a.png", "image/png", out.toByteArray())), ADMIN, null, 201), "$.key");
    }

    @Test
    void eachCategoryKeepsItsOwnLevelsSectionsAndTopics() throws Exception {
        Cambridge a = cambridge();
        Ielts b = ielts();

        // the second category has its own levels and its own section; Cambridge's doesn't see it
        assertThat(tree(getAs("/api/admin/lessons/categories/" + b.id() + "/tree", ADMIN, 200)).get("levels").toString())
                .contains("module", "lesson").doesNotContain("subtopic");
        assertThat(tree(getAs("/api/admin/lessons/categories/" + a.id() + "/sections", ADMIN, 200)).toString())
                .doesNotContain("reading");

        // a topic can't use another category's section, nor be copied into another category's items
        Map<String, Object> wrong = new HashMap<>();
        wrong.put("sectionId", b.reading());
        wrong.put("title", "Borrowed section");
        assertThat(call(post("/api/admin/lessons/nodes/" + a.page() + "/topics"), ADMIN, wrong, -1).getStatus())
                .isIn(400, 404);
        assertThat(call(post("/api/admin/lessons/nodes/" + a.page() + "/topics/copy"), ADMIN,
                Map.of("targetIds", List.of(b.page().toString())), -1).getStatus()).isIn(400, 404);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM section_topic WHERE category_id = ?", Integer.class, b.id()))
                .isEqualTo(1);
    }

    @Test
    void mediaReviewAndStudentPagesStayInTheirCategory() throws Exception {
        Cambridge a = cambridge();
        Ielts b = ielts();
        publish(a.topic(), "Light microscopes magnify.");
        publish(b.topic(), "Read the first sentence of each paragraph.");

        // the other category's picture can't go into a lesson
        String theirs = image(b.id());
        JsonNode opened = tree(call(post("/api/admin/lessons/topics/" + a.topic() + "/draft"), ADMIN, null, 201));
        String documentId = opened.get("document").get("id").asString();
        MockHttpServletResponse refused = call(put("/api/admin/lessons/documents/" + documentId + "/draft")
                .header("If-Match", "\"" + opened.get("document").get("draft").get("editVersion").asInt() + "\""), ADMIN,
                Map.of("body", doc(Map.of("type", "image", "attrs", Map.of("mediaKey", theirs, "alt", "x")))), 400);
        assertThat(refused.getContentAsString()).contains("bodyProblems");
        // and its media list is its own
        assertThat(getAs("/api/admin/lessons/categories/" + a.id() + "/media", ADMIN, 200).getContentAsString())
                .doesNotContain(theirs);

        // the review queue filtered by category lists only that category's versions
        String second = read(call(post("/api/admin/lessons/topics/" + b.topic() + "/draft"), ADMIN, null, 201),
                "$.document.id");
        call(put("/api/admin/lessons/documents/" + second + "/draft").header("If-Match", "\"0\""), ADMIN,
                Map.of("body", doc(paragraph("Version two."))), 200);
        call(post("/api/admin/lessons/documents/" + second + "/submit").header("If-Match", "\"1\""), ADMIN, null, 200);
        assertThat(tree(getAs("/api/review/lessons/queue?categoryId=" + a.id(), ADMIN, 200)).get("total").asInt()).isZero();
        assertThat(tree(getAs("/api/review/lessons/queue?categoryId=" + b.id(), ADMIN, 200)).get("total").asInt()).isOne();

        // students: each page shows its own category's sections, and another category's section is not found there
        JsonNode page = tree(getAs("/api/lessons/subtopics/" + b.page(), STUDENT, 200));
        assertThat(page.get("sections").toString()).contains("Reading");
        assertThat(page.toString()).doesNotContain(a.learn());
        getAs("/api/lessons/subtopics/" + b.page() + "/sections/" + a.learn(), STUDENT, 404);
        getAs("/api/lessons/subtopics/" + a.page() + "/sections/" + b.reading(), STUDENT, 404);
        assertThat(getAs("/api/lessons/subtopics/" + a.page() + "/sections/" + a.learn(), STUDENT, 200)
                .getContentAsString()).contains("Light microscopes").doesNotContain("first sentence");

        // a bookmark can't pair one category's page with the other's topic
        call(post("/api/lessons/bookmarks"), STUDENT, Map.of("nodeId", b.page().toString(), "topicId", a.topic()), 400);
    }

    @Test
    void purgingOneCategoryLeavesTheOtherUntouched() throws Exception {
        Cambridge a = cambridge();
        Ielts b = ielts();
        publish(a.topic(), "Light microscopes magnify.");
        publish(b.topic(), "Skim first.");
        call(put("/api/lessons/topics/" + a.topic() + "/progress"), STUDENT, null, 200);
        call(put("/api/lessons/topics/" + b.topic() + "/progress"), STUDENT, null, 200);

        // the catalogue deletes the second category: its items are unpublished first, then purged
        for (UUID n : List.of(b.page(), b.module())) {
            state(n, "DRAFT", 200);
        }
        call(post("/api/admin/lessons/categories/" + b.id() + "/purge"), ADMIN, null, 200);

        assertThat(jdbc.queryForObject("SELECT count(*) FROM learning_node WHERE category_id = ?", Integer.class, b.id()))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM topic_progress WHERE category_id = ?", Integer.class, b.id()))
                .isZero();
        // Cambridge is as it was: its lesson, its progress
        assertThat(getAs("/api/lessons/subtopics/" + a.page() + "/sections/" + a.learn(), STUDENT, 200)
                .getContentAsString()).contains("Light microscopes");
        assertThat(tree(getAs("/api/lessons/subtopics/" + a.page(), STUDENT, 200)).get("progress").get("completed").asInt())
                .isOne();
    }
}
