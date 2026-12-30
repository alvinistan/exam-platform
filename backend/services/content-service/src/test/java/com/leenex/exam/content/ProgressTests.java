package com.leenex.exam.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.leenex.exam.platform.security.TestTokens;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.JsonNode;

/** Learning Phase 10: lesson progress, bookmarks and the LessonTopicCompleted event (DESIGN §3.7, D9). */
class ProgressTests extends ContentTestSupport {

    private static final UUID OTHER_ID = UUID.randomUUID();
    private static final String OTHER = TestTokens.student(OTHER_ID);

    /** Biology › Cells (free) › Microscopes, and Molecules (paid) › Food tests; one Learn topic on each page. */
    record Fixture(UUID categoryId, UUID cells, UUID freePage, UUID paidPage, String learn, String core, String extra,
                   String paidTopic) {
    }

    private Fixture fixture() throws Exception {
        UUID c = category("chapter", "subject", "chapter", "subtopic");
        UUID biology = node(c, null, "Biology");
        UUID cells = node(c, biology, "Cell structure");
        UUID molecules = node(c, biology, "Biological molecules");
        UUID microscopes = node(c, cells, "Microscopes");
        UUID foodTests = node(c, molecules, "Food tests");
        for (UUID n : List.of(biology, cells, molecules, microscopes, foodTests)) {
            state(n, "PUBLISHED", 200);
        }
        String learn = jdbc.queryForObject("SELECT id::text FROM section_definition WHERE category_id = ? AND key = 'learn'",
                String.class, c);
        return new Fixture(c, cells, microscopes, foodTests, learn, topic(microscopes, learn, "Core Explanation"),
                topic(microscopes, learn, "Key Concepts"), topic(foodTests, learn, "Benedict's test"));
    }

    private String topic(UUID node, String section, String title) throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("sectionId", section);
        body.put("title", title);
        return read(call(post("/api/admin/lessons/nodes/" + node + "/topics"), ADMIN, body, 201), "$.id");
    }

    /** Writes, reviews and publishes a lesson for the topic; returns the document id. */
    private String publish(String topicId, String text) throws Exception {
        JsonNode opened = tree(call(post("/api/admin/lessons/topics/" + topicId + "/draft"), ADMIN, null, 201));
        String documentId = opened.get("document").get("id").asString();
        int edit = opened.get("document").get("draft").get("editVersion").asInt();
        int number = opened.get("document").get("draft").get("number").asInt();
        call(put("/api/admin/lessons/documents/" + documentId + "/draft").header("If-Match", "\"" + edit + "\""), ADMIN,
                Map.of("body", Map.of("type", "doc", "content", List.of(Map.of("type", "paragraph", "content",
                        List.of(Map.of("type", "text", "text", text)))))), 200);
        call(post("/api/admin/lessons/documents/" + documentId + "/submit").header("If-Match", "\"" + (edit + 1) + "\""),
                ADMIN, null, 200);
        call(post("/api/review/lessons/documents/" + documentId + "/versions/" + number + "/approve"), ADMIN, null, 200);
        call(post("/api/admin/lessons/documents/" + documentId + "/versions/" + number + "/publish"), ADMIN, null, 200);
        return documentId;
    }

    private JsonNode tree(MockHttpServletResponse r) throws Exception {
        return json.readTree(r.getContentAsString());
    }

    private MockHttpServletResponse done(String topicId, String token, int expected) throws Exception {
        return call(put("/api/lessons/topics/" + topicId + "/progress"), token, null, expected);
    }

    private JsonNode section(Fixture f, String token) throws Exception {
        return tree(getAs("/api/lessons/subtopics/" + f.freePage() + "/sections/" + f.learn(), token, 200));
    }

    @Test
    void markingTopicsDoneCountsOnThePageAndChapter() throws Exception {
        Fixture f = fixture();
        publish(f.core(), "Light microscopes magnify.");
        // Key Concepts has no lesson yet: it can't be marked, and doesn't count
        assertThat(done(f.extra(), STUDENT, 409).getContentAsString()).contains("isn't published");

        JsonNode page = tree(getAs("/api/lessons/subtopics/" + f.freePage(), STUDENT, 200));
        assertThat(page.get("progress").get("completed").asInt()).isZero();
        assertThat(page.get("progress").get("total").asInt()).isEqualTo(1);

        JsonNode mark = tree(done(f.core(), STUDENT, 200));
        assertThat(mark.get("versionNumber").asInt()).isEqualTo(1);
        done(f.core(), STUDENT, 200); // again: same row, no second event
        assertThat(section(f, STUDENT).get("topics").get(0).get("completedVersion").asInt()).isEqualTo(1);
        assertThat(tree(getAs("/api/lessons/subtopics/" + f.freePage(), STUDENT, 200)).get("progress").get("completed")
                .asInt()).isEqualTo(1);
        // another student's progress is their own
        assertThat(section(f, OTHER).get("topics").get(0).get("completedVersion").isNull()).isTrue();

        JsonNode chapter = tree(getAs("/api/lessons/chapters/" + f.cells() + "/progress", STUDENT, 200));
        assertThat(chapter).hasSize(1);
        assertThat(chapter.get(0).get("nodeId").asString()).isEqualTo(f.freePage().toString());
        assertThat(chapter.get(0).get("completed").asInt()).isEqualTo(1);
        getAs("/api/lessons/chapters/" + f.cells() + "/progress", null, 401);
        // the same, added up for each chapter of the category
        UUID category = jdbc.queryForObject("SELECT category_id FROM learning_node WHERE id = ?", UUID.class, f.cells());
        JsonNode all = tree(getAs("/api/lessons/categories/" + category + "/progress", STUDENT, 200));
        assertThat(all.get(0).get("nodeId").asString()).isEqualTo(f.cells().toString());
        assertThat(all.get(0).get("completed").asInt()).isEqualTo(1);
        assertThat(all.get(0).get("total").asInt()).isEqualTo(chapter.get(0).get("total").asInt());
        getAs("/api/lessons/categories/" + category + "/progress", null, 401);

        // one event, for learning-service, readable on the internal feed with a service token only
        List<Map<String, Object>> events = jdbc.queryForList("SELECT event_type, payload::text AS payload FROM outbox_event");
        assertThat(events).hasSize(1);
        assertThat(events.get(0).get("event_type")).isEqualTo("LessonTopicCompleted");
        assertThat((String) events.get(0).get("payload")).contains(STUDENT_ID.toString(), f.core(), "\"versionNumber\": 1",
                "\"sectionKey\": \"learn\"");
        getAs("/internal/events?after=0", STUDENT, 403);
        assertThat(getAs("/internal/events?after=0", TestTokens.builder().subject("learning-service").roles(com.leenex.exam.platform.security.PlatformJwt.ROLE_SERVICE).build(), 200).getContentAsString())
                .contains("LessonTopicCompleted");

        // undone
        call(delete("/api/lessons/topics/" + f.core() + "/progress"), STUDENT, null, 204);
        assertThat(section(f, STUDENT).get("topics").get(0).get("completedVersion").isNull()).isTrue();
    }

    @Test
    void aNewVersionShowsAsUpdatedAndProgressKeepsTheVersionRead() throws Exception {
        Fixture f = fixture();
        publish(f.core(), "Version one.");
        String bookmark = read(call(post("/api/lessons/bookmarks"), STUDENT,
                Map.of("nodeId", f.freePage().toString(), "topicId", f.core()), 201), "$.id");
        done(f.core(), STUDENT, 200);

        publish(f.core(), "Version two."); // version 2 replaces it
        JsonNode topic = section(f, STUDENT).get("topics").get(0);
        assertThat(topic.get("lesson").get("versionNumber").asInt()).isEqualTo(2);
        assertThat(topic.get("completedVersion").asInt()).isEqualTo(1); // "updated since you read it"
        // the bookmark still points at the topic
        assertThat(getAs("/api/lessons/bookmarks", STUDENT, 200).getContentAsString()).contains(bookmark, "Core Explanation");

        assertThat(tree(done(f.core(), STUDENT, 200)).get("versionNumber").asInt()).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_event", Integer.class)).isEqualTo(2);
    }

    @Test
    void lockedChaptersAndHiddenTopicsCantBeMarked() throws Exception {
        Fixture f = fixture();
        publish(f.paidTopic(), "Brick red.");
        assertThat(done(f.paidTopic(), STUDENT, 403).getContentAsString()).contains("SUBSCRIPTION_REQUIRED");
        PLANS.put(f.categoryId(), java.util.Set.of(STUDENT_ID));
        done(f.paidTopic(), STUDENT, 200);

        publish(f.core(), "Text.");
        call(put("/api/admin/lessons/topics/" + f.core()), ADMIN, Map.of("title", "Core Explanation",
                "studentVisible", false, "version", 0), 200);
        done(f.core(), STUDENT, 404);
        done(UUID.randomUUID().toString(), STUDENT, 404);
        done(f.core(), null, 401);
    }

    @Test
    void bookmarksSaveOnceListWhatStudentsSeeAndStayPrivate() throws Exception {
        Fixture f = fixture();
        Map<String, Object> page = Map.of("nodeId", f.freePage().toString());
        JsonNode saved = tree(call(post("/api/lessons/bookmarks"), STUDENT, page, 201));
        assertThat(saved.get("nodeTitle").asString()).isEqualTo("Microscopes");
        assertThat(saved.get("chapterId").asString()).isEqualTo(f.cells().toString());
        assertThat(saved.get("topicId").isNull()).isTrue();
        // saving again returns the same bookmark
        assertThat(read(call(post("/api/lessons/bookmarks"), STUDENT, page, 201), "$.id").toString())
                .isEqualTo(saved.get("id").asString());
        // a locked page can be saved too (titles only)
        call(post("/api/lessons/bookmarks"), STUDENT, Map.of("nodeId", f.paidPage().toString(), "topicId", f.paidTopic()),
                201);
        // a topic of another page is refused
        call(post("/api/lessons/bookmarks"), STUDENT, Map.of("nodeId", f.freePage().toString(), "topicId", f.paidTopic()),
                400);
        assertThat(tree(getAs("/api/lessons/subtopics/" + f.freePage(), STUDENT, 200)).get("bookmarked").asBoolean())
                .isTrue();

        JsonNode list = tree(getAs("/api/lessons/bookmarks", STUDENT, 200));
        assertThat(list).hasSize(2);
        assertThat(list.get(0).get("topicTitle").asString()).isEqualTo("Benedict's test"); // newest first
        assertThat(tree(getAs("/api/lessons/bookmarks", OTHER, 200))).isEmpty();
        // someone else's bookmark can't be removed
        call(delete("/api/lessons/bookmarks/" + saved.get("id").asString()), OTHER, null, 404);

        // an unpublished page drops out of the list but the bookmark is kept
        state(f.paidPage(), "DRAFT", 200);
        assertThat(tree(getAs("/api/lessons/bookmarks", STUDENT, 200))).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM bookmark WHERE student_id = ?", Integer.class, STUDENT_ID))
                .isEqualTo(2);
        // and an unpublished page can't be saved
        call(post("/api/lessons/bookmarks"), STUDENT, Map.of("nodeId", f.paidPage().toString()), 404);

        call(delete("/api/lessons/bookmarks/" + saved.get("id").asString()), STUDENT, null, 204);
        assertThat(tree(getAs("/api/lessons/bookmarks", STUDENT, 200))).isEmpty();
    }

    @Test
    void aFileShownToStudentsKeepsItsRights() throws Exception {
        Fixture f = fixture();
        java.awt.image.BufferedImage image = new java.awt.image.BufferedImage(20, 20,
                java.awt.image.BufferedImage.TYPE_INT_RGB);
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(image, "png", out);
        String key = read(call(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .multipart("/api/admin/lessons/categories/" + f.categoryId() + "/media")
                .file(new org.springframework.mock.web.MockMultipartFile("file", "a.png", "image/png", out.toByteArray())),
                ADMIN, null, 201), "$.key");
        Map<String, Object> details = new HashMap<>(Map.of("altText", "A cell", "rightsStatus", "OWNED",
                "reviewStatus", "CHECKED", "version", 0));
        call(put("/api/admin/lessons/media/" + key), ADMIN, details, 200);

        JsonNode opened = tree(call(post("/api/admin/lessons/topics/" + f.core() + "/draft"), ADMIN, null, 201));
        String documentId = opened.get("document").get("id").asString();
        call(put("/api/admin/lessons/documents/" + documentId + "/draft").header("If-Match", "\"0\""), ADMIN,
                Map.of("body", Map.of("type", "doc", "content", List.of(Map.of("type", "image", "attrs",
                        Map.of("mediaKey", key, "alt", "A cell"))))), 200);
        call(post("/api/admin/lessons/documents/" + documentId + "/submit").header("If-Match", "\"1\""), ADMIN, null, 200);
        call(post("/api/review/lessons/documents/" + documentId + "/versions/1/approve"), ADMIN, null, 200);
        call(post("/api/admin/lessons/documents/" + documentId + "/versions/1/publish"), ADMIN, null, 200);

        details.put("rightsStatus", "UNKNOWN");
        details.put("version", 1);
        assertThat(call(put("/api/admin/lessons/media/" + key), ADMIN, details, 409).getContentAsString())
                .contains("published lesson");
        details.put("rightsStatus", "LICENSED"); // another known licence is fine
        call(put("/api/admin/lessons/media/" + key), ADMIN, details, 200);
        details.put("reviewStatus", "UNCHECKED");
        details.put("version", 2);
        call(put("/api/admin/lessons/media/" + key), ADMIN, details, 409);
        call(post("/api/admin/lessons/documents/" + documentId + "/unpublish"), ADMIN, Map.of("note", "Rights query."),
                200);
        call(put("/api/admin/lessons/media/" + key), ADMIN, details, 200);
    }
}
