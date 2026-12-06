package com.leenex.exam.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.leenex.exam.platform.security.TestTokens;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import tools.jackson.databind.JsonNode;

/**
 * Learning Phase 9: review and publication of lesson versions (DESIGN §3.5, decision D5), and students reading the
 * published lessons of a section.
 */
class LessonReviewTests extends ContentTestSupport {

    private static final UUID REVIEWER_ID = UUID.randomUUID();
    private static final String REVIEWER = TestTokens.reviewer(REVIEWER_ID);

    /** Biology › Cell structure (free) › Microscopes and Biology › Molecules (paid) › Food tests, each with one topic. */
    record Fixture(UUID categoryId, UUID freePage, UUID paidPage, String learn, String freeTopic, String paidTopic) {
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
        return new Fixture(c, microscopes, foodTests, learn, topic(microscopes, learn, "Core Explanation"),
                topic(foodTests, learn, "Benedict's test"));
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

    /** Opens a draft for the topic, saves the body and returns the document id. */
    private String draft(String topicId, Object body) throws Exception {
        JsonNode opened = tree(call(post("/api/admin/lessons/topics/" + topicId + "/draft"), ADMIN, null, 201));
        String documentId = opened.get("document").get("id").asString();
        int edit = opened.get("document").get("draft").get("editVersion").asInt();
        call(put("/api/admin/lessons/documents/" + documentId + "/draft").header("If-Match", "\"" + edit + "\""), ADMIN,
                Map.of("body", body), 200);
        return documentId;
    }

    private MockHttpServletResponse submit(String documentId, int editVersion, int expected) throws Exception {
        return call(post("/api/admin/lessons/documents/" + documentId + "/submit").header("If-Match", "\"" + editVersion + "\""),
                ADMIN, null, expected);
    }

    private MockHttpServletResponse review(String documentId, int number, String action, String token, String note,
                                           int expected) throws Exception {
        return call(post("/api/review/lessons/documents/" + documentId + "/versions/" + number + "/" + action), token,
                note == null ? null : Map.of("note", note), expected);
    }

    private MockHttpServletResponse admin(String documentId, String path, String note, int expected) throws Exception {
        return call(post("/api/admin/lessons/documents/" + documentId + path), ADMIN,
                note == null ? null : Map.of("note", note), expected);
    }

    private String sectionUrl(UUID page, String section) {
        return "/api/lessons/subtopics/" + page + "/sections/" + section;
    }

    @Test
    void aVersionGoesThroughReviewBeforeStudentsSeeIt() throws Exception {
        Fixture f = fixture();
        String documentId = draft(f.freeTopic(), doc(paragraph("Light microscopes use lenses.")));

        // nothing published yet: the student sees the topic, with no lesson
        JsonNode before = tree(getAs(sectionUrl(f.freePage(), f.learn()), STUDENT, 200));
        assertThat(before.get("topics").get(0).get("title").asString()).isEqualTo("Core Explanation");
        assertThat(before.get("topics").get(0).get("lesson").isNull()).isTrue();

        // submit needs the current edit version; an old one is refused
        submit(documentId, 0, 409);
        JsonNode submitted = tree(submit(documentId, 1, 200));
        assertThat(submitted.get("document").get("draft").isNull()).isTrue();
        assertThat(submitted.get("document").get("pending").get("status").asString()).isEqualTo("IN_REVIEW");
        // while it is in review there is no new draft, and no saving
        call(post("/api/admin/lessons/topics/" + f.freeTopic() + "/draft"), ADMIN, null, 409);
        call(put("/api/admin/lessons/documents/" + documentId + "/draft").header("If-Match", "\"1\""), ADMIN,
                Map.of("body", doc(paragraph("Sneaky edit."))), 409);
        // and it can't be published before it is approved
        admin(documentId, "/versions/1/publish", null, 409);

        // the reviewer's queue lists it; a student can't see the queue
        getAs("/api/review/lessons/queue", STUDENT, 403);
        JsonNode queue = tree(getAs("/api/review/lessons/queue?categoryId=" + f.categoryId(), REVIEWER, 200));
        assertThat(queue.get("total").asInt()).isEqualTo(1);
        assertThat(queue.get("items").get(0).get("topicTitle").asString()).isEqualTo("Core Explanation");
        assertThat(queue.get("items").get(0).get("submittedBy").asString()).isEqualTo(ADMIN_ID.toString());
        JsonNode view = tree(getAs("/api/review/lessons/documents/" + documentId + "/versions/1", REVIEWER, 200));
        assertThat(view.get("version").get("body").toString()).contains("Light microscopes use lenses.");
        assertThat(view.get("published").isNull()).isTrue();

        // a reviewer approves, but can't publish (ADMIN only)
        JsonNode approved = tree(review(documentId, 1, "approve", REVIEWER, "Accurate.", 200));
        assertThat(approved.get("version").get("status").asString()).isEqualTo("APPROVED");
        review(documentId, 1, "approve", REVIEWER, null, 409); // not in review any more
        call(post("/api/admin/lessons/documents/" + documentId + "/versions/1/publish"), REVIEWER, null, 403);
        assertThat(tree(getAs("/api/review/lessons/queue?status=APPROVED&categoryId=" + f.categoryId(), REVIEWER, 200))
                .get("total").asInt()).isEqualTo(1);

        JsonNode published = tree(admin(documentId, "/versions/1/publish", null, 200));
        assertThat(published.get("document").get("published").get("number").asInt()).isEqualTo(1);
        assertThat(published.get("document").get("pending").isNull()).isTrue();

        // the student now reads it
        JsonNode after = tree(getAs(sectionUrl(f.freePage(), f.learn()), STUDENT, 200));
        JsonNode lesson = after.get("topics").get(0).get("lesson");
        assertThat(lesson.get("versionNumber").asInt()).isEqualTo(1);
        assertThat(lesson.get("status").asString()).isEqualTo("PUBLISHED");
        assertThat(lesson.get("body").toString()).contains("Light microscopes use lenses.");
        assertThat(lesson.get("publishedAt").isNull()).isFalse();

        // the history records each step with who did it
        List<String> actions = jdbc.queryForList("SELECT action FROM version_event WHERE document_id = ?::uuid "
                + "ORDER BY created_at, id", String.class, documentId);
        assertThat(actions).containsExactly("DRAFT_CREATED", "SUBMITTED", "APPROVED", "PUBLISHED");
        assertThat(jdbc.queryForObject("SELECT actor_id::text FROM version_event WHERE document_id = ?::uuid AND action = 'APPROVED'",
                String.class, documentId)).isEqualTo(REVIEWER_ID.toString());
        assertThat(jdbc.queryForList("SELECT action FROM audit_event WHERE action LIKE 'LESSON_%' AND summary ->> 'documentId' = ?",
                String.class, documentId)).contains("LESSON_SUBMITTED", "LESSON_APPROVED", "LESSON_PUBLISHED");
    }

    @Test
    void sendBackRejectRollBackAndUnpublish() throws Exception {
        Fixture f = fixture();
        String documentId = draft(f.freeTopic(), doc(paragraph("Version one.")));
        submit(documentId, 1, 200);

        // sending back and rejecting need a note
        review(documentId, 1, "send-back", REVIEWER, null, 400);
        review(documentId, 1, "send-back", REVIEWER, " ", 400);
        review(documentId, 1, "send-back", REVIEWER, "Explain magnification.", 200);
        // it is a draft again, editable from where it was
        call(put("/api/admin/lessons/documents/" + documentId + "/draft").header("If-Match", "\"1\""), ADMIN,
                Map.of("body", doc(paragraph("Version one, with magnification."))), 200);
        submit(documentId, 2, 200);
        review(documentId, 1, "approve", ADMIN, null, 200); // an admin may review too
        admin(documentId, "/versions/1/publish", null, 200);

        // version 2 is rejected: final, and the topic can start a new draft afterwards
        String second = draft(f.freeTopic(), doc(paragraph("Version two.")));
        assertThat(second).isEqualTo(documentId);
        submit(documentId, 1, 200);
        review(documentId, 2, "reject", REVIEWER, null, 400);
        JsonNode rejected = tree(review(documentId, 2, "reject", REVIEWER, "Off the syllabus.", 200));
        assertThat(rejected.get("version").get("status").asString()).isEqualTo("REJECTED");
        review(documentId, 2, "approve", REVIEWER, null, 409);
        call(post("/api/admin/lessons/topics/" + f.freeTopic() + "/draft"), ADMIN, null, 201).getContentAsString();
        call(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .delete("/api/admin/lessons/documents/" + documentId + "/draft"), ADMIN, null, 204);

        // version 3 replaces version 1, which becomes SUPERSEDED
        draft(f.freeTopic(), doc(paragraph("Version three.")));
        submit(documentId, 1, 200);
        review(documentId, 4, "approve", REVIEWER, null, 200); // 3 was the discarded draft; numbers aren't reused
        admin(documentId, "/versions/4/publish", null, 200);
        assertThat(status(documentId, 1)).isEqualTo("SUPERSEDED");
        assertThat(tree(getAs(sectionUrl(f.freePage(), f.learn()), STUDENT, 200)).toString()).contains("Version three.");

        // roll back to version 1; only versions published before can be put back
        admin(documentId, "/versions/2/rollback", null, 409);
        admin(documentId, "/versions/1/rollback", "Version 4 has a mistake.", 200);
        assertThat(status(documentId, 1)).isEqualTo("PUBLISHED");
        assertThat(status(documentId, 4)).isEqualTo("SUPERSEDED");
        assertThat(tree(getAs(sectionUrl(f.freePage(), f.learn()), STUDENT, 200)).toString())
                .contains("Version one, with magnification.");

        // unpublishing needs a reason, then students see the topic without a lesson
        admin(documentId, "/unpublish", null, 400);
        admin(documentId, "/unpublish", "Being rewritten.", 200);
        assertThat(status(documentId, 1)).isEqualTo("ARCHIVED");
        assertThat(tree(getAs(sectionUrl(f.freePage(), f.learn()), STUDENT, 200)).get("topics").get(0).get("lesson")
                .isNull()).isTrue();
        admin(documentId, "/unpublish", "Again.", 409);
        // and an archived version can be published again
        admin(documentId, "/versions/1/rollback", null, 200);
        assertThat(status(documentId, 1)).isEqualTo("PUBLISHED");
    }

    @Test
    void submittingAndPublishingCheckTheLessonAndItsMedia() throws Exception {
        Fixture f = fixture();
        // an empty lesson isn't sent for review
        JsonNode opened = tree(call(post("/api/admin/lessons/topics/" + f.freeTopic() + "/draft"), ADMIN, null, 201));
        String documentId = opened.get("document").get("id").asString();
        assertThat(tree(submit(documentId, 0, 400)).toString()).contains("EMPTY");

        // an image of unknown rights can go to review (with a warning) but not to students
        String image = upload(f.categoryId());
        Map<String, Object> body = doc(paragraph("Onion cells."), Map.of("type", "image", "attrs",
                Map.of("mediaKey", image, "alt", "Onion cells")));
        call(put("/api/admin/lessons/documents/" + documentId + "/draft").header("If-Match", "\"0\""), ADMIN,
                Map.of("body", body), 200);
        submit(documentId, 1, 200);
        review(documentId, 1, "approve", REVIEWER, null, 200);
        MockHttpServletResponse blocked = admin(documentId, "/versions/1/publish", null, 409);
        assertThat(blocked.getContentAsString()).contains("PUBLISH_BLOCKED", "mediaProblems", "unknown rights");

        int version = tree(getAs("/api/admin/lessons/media/" + image, ADMIN, 200)).get("version").asInt();
        Map<String, Object> details = new HashMap<>();
        details.put("altText", "Onion cells");
        details.put("rightsStatus", "OWNED");
        details.put("version", version);
        call(put("/api/admin/lessons/media/" + image), ADMIN, details, 200);
        assertThat(admin(documentId, "/versions/1/publish", null, 409).getContentAsString()).contains("hasn't been checked");
        details.put("reviewStatus", "CHECKED");
        details.put("version", version + 1);
        call(put("/api/admin/lessons/media/" + image), ADMIN, details, 200);
        admin(documentId, "/versions/1/publish", null, 200);

        // students get the file's signed link and what to show, nothing internal
        JsonNode section = tree(getAs(sectionUrl(f.freePage(), f.learn()), STUDENT, 200));
        JsonNode file = section.get("media").get(image);
        assertThat(file.get("url").asString()).startsWith("/api/lessons/media/" + image);
        assertThat(file.get("altText").asString()).isEqualTo("Onion cells");
        assertThat(file.has("rightsStatus")).isFalse();
        assertThat(file.has("knowledgeIds")).isFalse();
        // the file a published lesson uses can't be deleted
        deleteAs("/api/admin/lessons/media/" + image, ADMIN, 409);
    }

    @Test
    void lockedChaptersHiddenTopicsAndThePreview() throws Exception {
        Fixture f = fixture();
        String documentId = draft(f.paidTopic(), doc(paragraph("Benedict's reagent turns brick red.")));
        submit(documentId, 1, 200);
        review(documentId, 1, "approve", REVIEWER, null, 200);
        admin(documentId, "/versions/1/publish", null, 200);

        // the paid chapter: no plan, no lessons (the topic list on the page still shows titles)
        PLANS.clear();
        MockHttpServletResponse locked = getAs(sectionUrl(f.paidPage(), f.learn()), STUDENT, 403);
        assertThat(locked.getContentAsString()).contains("SUBSCRIPTION_REQUIRED", "NO_PLAN").doesNotContain("brick red");
        PLANS.put(f.categoryId(), Set.of(STUDENT_ID));
        assertThat(getAs(sectionUrl(f.paidPage(), f.learn()), STUDENT, 200).getContentAsString()).contains("brick red");
        PLANS.clear();
        getAs(sectionUrl(f.paidPage(), f.learn()), null, 401);

        // a section that isn't on the page, or a page that isn't published, is not found
        String other = jdbc.queryForObject("SELECT id::text FROM section_definition WHERE category_id = ? AND key <> 'learn' "
                + "LIMIT 1", String.class, f.categoryId());
        call(put("/api/admin/lessons/nodes/" + f.freePage() + "/section-overrides"), ADMIN,
                Map.of("overrides", List.of(Map.of("sectionId", other, "enabled", false))), 200);
        getAs(sectionUrl(f.freePage(), other), STUDENT, 404);
        getAs(sectionUrl(f.freePage(), UUID.randomUUID().toString()), STUDENT, 404);

        // a topic for admins only isn't sent to students
        String hidden = topic(f.freePage(), f.learn(), "Teacher notes");
        call(put("/api/admin/lessons/topics/" + hidden), ADMIN, Map.of("title", "Teacher notes",
                "studentVisible", false, "version", 0), 200);
        JsonNode section = tree(getAs(sectionUrl(f.freePage(), f.learn()), STUDENT, 200));
        assertThat(section.get("topics").toString()).doesNotContain("Teacher notes");

        // the admin preview shows the newest version of every topic, labelled, including admin-only topics
        draft(hidden, doc(paragraph("Only for teachers.")));
        JsonNode preview = tree(getAs("/api/admin/lessons/nodes/" + f.freePage() + "/sections/" + f.learn() + "/preview",
                ADMIN, 200));
        assertThat(preview.get("preview").asBoolean()).isTrue();
        assertThat(preview.get("topics").toString()).contains("Teacher notes", "Only for teachers.", "\"status\":\"DRAFT\"");
        getAs("/api/admin/lessons/nodes/" + f.freePage() + "/sections/" + f.learn() + "/preview", STUDENT, 403);
    }

    private String status(String documentId, int number) {
        return jdbc.queryForObject("SELECT status FROM document_version WHERE document_id = ?::uuid AND number = ?",
                String.class, documentId, number);
    }

    private String upload(UUID categoryId) throws Exception {
        BufferedImage image = new BufferedImage(40, 30, BufferedImage.TYPE_INT_ARGB);
        image.setRGB(3, 3, 0xff00ff00);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        MockHttpServletResponse r = call(multipart("/api/admin/lessons/categories/" + categoryId + "/media")
                .file(new MockMultipartFile("file", "cells.png", "application/octet-stream", out.toByteArray())), ADMIN,
                null, 201);
        return read(r, "$.key");
    }
}
