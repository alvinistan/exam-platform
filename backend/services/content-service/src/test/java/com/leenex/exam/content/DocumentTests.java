package com.leenex.exam.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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

/** Learning Phase 7: lesson documents, drafts, the block allowlist and lesson media (DESIGN §3.5, §3.6). */
class DocumentTests extends ContentTestSupport {

    record Topic(UUID categoryId, UUID subtopicId, String topicId, String sectionId) {
    }

    private Topic topic() throws Exception {
        UUID c = category("chapter", "subject", "chapter", "subtopic");
        UUID chapter = node(c, node(c, null, "Biology"), "Cell structure");
        UUID subtopic = node(c, chapter, "Microscopes");
        String learn = jdbc.queryForObject("SELECT id::text FROM section_definition WHERE category_id = ? AND key = 'learn'",
                String.class, c);
        Map<String, Object> body = new HashMap<>();
        body.put("sectionId", learn);
        body.put("title", "Core Explanation");
        String topicId = read(call(post("/api/admin/lessons/nodes/" + subtopic + "/topics"), ADMIN, body, 201), "$.id");
        return new Topic(c, subtopic, topicId, learn);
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

    private MockHttpServletResponse save(String documentId, int editVersion, Object body, int expected) throws Exception {
        return call(put("/api/admin/lessons/documents/" + documentId + "/draft").header("If-Match", "\"" + editVersion + "\""),
                ADMIN, Map.of("body", body), expected);
    }

    @Test
    void aDraftIsOpenedSavedWithIfMatchAndDiscarded() throws Exception {
        Topic t = topic();
        JsonNode none = tree(getAs("/api/admin/lessons/topics/" + t.topicId() + "/document", ADMIN, 200));
        assertThat(none.get("document").isNull()).isTrue();
        assertThat(none.get("topic").get("sectionKey").asString()).isEqualTo("learn");
        assertThat(none.get("topic").get("allowedBlocks").size()).isGreaterThan(5);

        JsonNode opened = tree(call(post("/api/admin/lessons/topics/" + t.topicId() + "/draft"), ADMIN, null, 201));
        String documentId = opened.get("document").get("id").asString();
        JsonNode draft = opened.get("document").get("draft");
        assertThat(draft.get("number").asInt()).isEqualTo(1);
        assertThat(draft.get("status").asString()).isEqualTo("DRAFT");
        assertThat(draft.get("editVersion").asInt()).isZero();
        assertThat(draft.get("validationStatus").asString()).isEqualTo("WARNINGS"); // empty
        call(post("/api/admin/lessons/topics/" + t.topicId() + "/draft"), ADMIN, null, 409); // one draft at a time

        Map<String, Object> body = doc(
                Map.of("type", "heading", "attrs", Map.of("level", 2), "content", List.of(Map.of("type", "text", "text", "Light microscopes"))),
                Map.of("type", "paragraph", "attrs", Map.of("style", "color:red", "class", "x"), "content", List.of(
                        Map.of("type", "text", "text", "Magnification", "marks", List.of(Map.of("type", "bold"))),
                        Map.of("type", "text", "text", " is image size over object size."))),
                Map.of("type", "callout", "attrs", Map.of("tone", "misconception"), "content", List.of(paragraph("Bigger isn't clearer."))),
                Map.of("type", "equation", "attrs", Map.of("latex", "M = \\frac{I}{A}")),
                Map.of("type", "question", "attrs", Map.of("kind", "MCQ", "prompt", "Which limits detail?",
                        "options", List.of(Map.of("text", "Resolution", "correct", true), Map.of("text", "Magnification", "correct", false)),
                        "hint", "Think of two points.")));
        MockHttpServletResponse saved = save(documentId, 0, body, 200);
        assertThat(saved.getHeader("ETag")).isEqualTo("\"1\"");
        JsonNode v = tree(saved);
        assertThat(v.get("editVersion").asInt()).isEqualTo(1);
        assertThat(v.get("validationStatus").asString()).isEqualTo("PASSED");
        assertThat(v.get("words").asInt()).isGreaterThan(10);
        // attributes that aren't on the list are dropped, not stored
        assertThat(v.get("body").get("content").get(1).has("attrs")).isFalse();
        String text = jdbc.queryForObject("SELECT body_text FROM document_version WHERE document_id = ?::uuid", String.class, documentId);
        assertThat(text).contains("Magnification", "Resolution", "M = \\frac{I}{A}");

        save(documentId, 0, body, 409); // stale: someone saved since
        MockHttpServletResponse conflict = save(documentId, 0, body, 409);
        assertThat(read(conflict, "$.currentEditVersion").toString()).isEqualTo("1");
        call(put("/api/admin/lessons/documents/" + documentId + "/draft"), ADMIN, Map.of("body", body), 400); // no If-Match

        deleteAs("/api/admin/lessons/documents/" + documentId + "/draft", ADMIN, 204);
        JsonNode after = tree(getAs("/api/admin/lessons/topics/" + t.topicId() + "/document", ADMIN, 200));
        assertThat(after.get("document").get("draft").isNull()).isTrue();
        assertThat(after.get("document").get("events").get(0).get("action").asString()).isEqualTo("DRAFT_DISCARDED");
        assertThat(after.get("document").get("events").get(1).get("action").asString()).isEqualTo("DRAFT_CREATED");
        deleteAs("/api/admin/lessons/documents/" + documentId + "/draft", ADMIN, 404);

        // numbers keep increasing
        JsonNode again = tree(call(post("/api/admin/lessons/topics/" + t.topicId() + "/draft"), ADMIN, null, 201));
        assertThat(again.get("document").get("draft").get("number").asInt()).isEqualTo(2);

        JsonNode states = tree(getAs("/api/admin/lessons/nodes/" + t.subtopicId() + "/documents", ADMIN, 200));
        assertThat(states.get(0).get("draftNumber").asInt()).isEqualTo(2);
        assertThat(states.get(0).get("publishedNumber").isNull()).isTrue();
    }

    @Test
    void theAllowlistAndTheSectionDecideWhatABodyMayHold() throws Exception {
        Topic t = topic();
        jdbc.update("UPDATE section_definition SET content_types = ARRAY['heading','paragraph','list'] WHERE id = ?::uuid",
                t.sectionId());
        String documentId = tree(call(post("/api/admin/lessons/topics/" + t.topicId() + "/draft"), ADMIN, null, 201))
                .get("document").get("id").asString();

        Map<String, Object> table = Map.of("type", "table", "content", List.of(Map.of("type", "tableRow", "content",
                List.of(Map.of("type", "tableCell", "content", List.of(paragraph("x")))))));
        MockHttpServletResponse refused = save(documentId, 0, doc(table), 400);
        assertThat(refused.getContentAsString()).contains("doesn’t use tables");

        save(documentId, 0, doc(Map.of("type", "iframe", "attrs", Map.of("src", "https://evil.example"))), 400);
        save(documentId, 0, doc(Map.of("type", "heading", "attrs", Map.of("level", 1), "content",
                List.of(Map.of("type", "text", "text", "Title")))), 400);
        MockHttpServletResponse link = save(documentId, 0, doc(Map.of("type", "paragraph", "content", List.of(
                Map.of("type", "text", "text", "click", "marks", List.of(Map.of("type", "link",
                        "attrs", Map.of("href", "javascript:alert(1)"))))))), 400);
        assertThat(link.getContentAsString()).contains("https:// or mailto:");
        save(documentId, 0, doc(Map.of("type", "paragraph", "content", List.of(Map.of("type", "text", "text", "x",
                "marks", List.of(Map.of("type", "textStyle", "attrs", Map.of("color", "red"))))))), 400);
        save(documentId, 0, doc(Map.of("type", "bulletList", "content", List.of(Map.of("type", "listItem", "content",
                List.of(Map.of("type", "heading", "attrs", Map.of("level", 2))))))), 400);
        save(documentId, 0, Map.of("type", "not-a-doc"), 400);

        // a list and a link that are allowed
        JsonNode ok = tree(save(documentId, 0, doc(Map.of("type", "bulletList", "content", List.of(Map.of("type", "listItem",
                "content", List.of(Map.of("type", "paragraph", "content", List.of(Map.of("type", "text", "text", "Read",
                        "marks", List.of(Map.of("type", "link", "attrs", Map.of("href", "https://example.org",
                                "target", "_blank", "onclick", "x"))))))))))), 200));
        JsonNode mark = ok.get("body").get("content").get(0).get("content").get(0).get("content").get(0)
                .get("content").get(0).get("marks").get(0);
        assertThat(mark.get("attrs").properties()).hasSize(1); // only href is kept

        // the body can't be larger than 512 KB
        String big = "x".repeat(19_000);
        Object[] many = new Object[30];
        for (int i = 0; i < many.length; i++) {
            many[i] = paragraph(big);
        }
        save(documentId, 1, doc(many), 400);
    }

    @Test
    void mediaIsUploadedCheckedServedAndKeptWhileUsed() throws Exception {
        Topic t = topic();
        Topic other = topic();
        String image = upload(t.categoryId(), png(), "cells.png", 201);
        String elsewhere = upload(other.categoryId(), png(), "x.png", 201);
        String pdf = upload(t.categoryId(), "%PDF-1.4\n1 0 obj << /Type /Catalog >> endobj\n%%EOF\n".getBytes(), "sheet.pdf", 201);
        upload(t.categoryId(), "%PDF-1.4\n1 0 obj << /OpenAction << /S /JavaScript /JS (app.alert(1)) >> >> endobj\n%%EOF\n"
                .getBytes(), "bad.pdf", 400);
        upload(t.categoryId(), "<svg onload=alert(1)>".getBytes(), "x.svg", 400);
        assertThat(image).endsWith(".png");
        assertThat(pdf).endsWith(".pdf");

        JsonNode library = tree(getAs("/api/admin/lessons/categories/" + t.categoryId() + "/media", ADMIN, 200));
        assertThat(library.get("total").asInt()).isEqualTo(2);
        JsonNode images = tree(getAs("/api/admin/lessons/categories/" + t.categoryId() + "/media?kind=IMAGE", ADMIN, 200));
        assertThat(images.get("items").get(0).get("rightsStatus").asString()).isEqualTo("UNKNOWN");
        assertThat(images.get("items").get(0).get("width").asInt()).isEqualTo(40);

        // served by its signed link without a sign-in; a changed signature is refused
        String url = images.get("items").get(0).get("url").asString();
        MockHttpServletResponse served = getAs(url, null, 200);
        assertThat(served.getContentType()).isEqualTo("image/png");
        assertThat(served.getHeader("Content-Security-Policy")).contains("sandbox");
        getAs(url.replaceAll("sig=.", "sig=A"), null, 404);
        String pdfUrl = tree(getAs("/api/admin/lessons/media/" + pdf, ADMIN, 200)).get("url").asString();
        assertThat(getAs(pdfUrl, null, 200).getHeader("Content-Disposition")).startsWith("attachment;");

        String documentId = tree(call(post("/api/admin/lessons/topics/" + t.topicId() + "/draft"), ADMIN, null, 201))
                .get("document").get("id").asString();
        Map<String, Object> picture = Map.of("type", "image", "attrs", Map.of("mediaKey", image, "alt", "Onion cells"));
        save(documentId, 0, doc(Map.of("type", "image", "attrs", Map.of("mediaKey", image))), 400); // no alt text
        save(documentId, 0, doc(Map.of("type", "image", "attrs", Map.of("mediaKey", elsewhere, "alt", "x"))), 400);
        save(documentId, 0, doc(Map.of("type", "image", "attrs", Map.of("mediaKey", pdf, "alt", "x"))), 400);
        JsonNode warned = tree(save(documentId, 0, doc(picture, Map.of("type", "download",
                "attrs", Map.of("mediaKey", pdf, "label", "Worksheet"))), 200));
        assertThat(warned.get("validationStatus").asString()).isEqualTo("WARNINGS");
        assertThat(warned.get("validationReport").toString()).contains("MEDIA_RIGHTS_UNKNOWN", "MEDIA_UNCHECKED");

        // record the rights and check both files: the same body now passes
        for (String key : List.of(image, pdf)) {
            int version = tree(getAs("/api/admin/lessons/media/" + key, ADMIN, 200)).get("version").asInt();
            Map<String, Object> details = new HashMap<>();
            details.put("altText", key.equals(image) ? "Onion cells under a light microscope" : null);
            details.put("rightsStatus", "OWNED");
            details.put("reviewStatus", "CHECKED");
            details.put("knowledgeIds", List.of("C01-S01-K001"));
            details.put("version", version);
            call(put("/api/admin/lessons/media/" + key), ADMIN, details, 200);
            call(put("/api/admin/lessons/media/" + key), ADMIN, details, 409); // stale
        }
        JsonNode passed = tree(save(documentId, 1, warned.get("body"), 200));
        assertThat(passed.get("validationStatus").asString()).isEqualTo("PASSED");
        JsonNode topicDoc = tree(getAs("/api/admin/lessons/topics/" + t.topicId() + "/document", ADMIN, 200));
        assertThat(topicDoc.get("media").get(image).get("url").asString()).startsWith("/api/lessons/media/");

        // a file in use can't be deleted; once the draft is gone it can
        deleteAs("/api/admin/lessons/media/" + image, ADMIN, 409);
        deleteAs("/api/admin/lessons/documents/" + documentId + "/draft", ADMIN, 204);
        deleteAs("/api/admin/lessons/media/" + image, ADMIN, 204);
        getAs(url, null, 404);
        assertThat(java.nio.file.Files.exists(java.nio.file.Path.of(MEDIA_DIR, image))).isFalse();
    }

    @Test
    void versionsThatLeftDraftAreFrozenAndProtectTheirTopic() throws Exception {
        Topic t = topic();
        String documentId = tree(call(post("/api/admin/lessons/topics/" + t.topicId() + "/draft"), ADMIN, null, 201))
                .get("document").get("id").asString();
        save(documentId, 0, doc(paragraph("Version one.")), 200);
        // through review to published (Learning Phase 9)
        call(post("/api/admin/lessons/documents/" + documentId + "/submit").header("If-Match", "\"1\""), ADMIN, null, 200);
        call(post("/api/review/lessons/documents/" + documentId + "/versions/1/approve"), ADMIN, null, 200);
        call(post("/api/admin/lessons/documents/" + documentId + "/versions/1/publish"), ADMIN, null, 200);

        assertThatThrownBy(() -> jdbc.update("UPDATE document_version SET body = '{\"type\":\"doc\"}' WHERE document_id = ?::uuid",
                documentId)).hasMessageContaining("cannot change");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM document_version WHERE document_id = ?::uuid", documentId))
                .hasMessageContaining("cannot be deleted");
        assertThatThrownBy(() -> jdbc.update("INSERT INTO document_version (id, document_id, number, status, body) "
                + "VALUES (gen_random_uuid(), ?::uuid, 9, 'PUBLISHED', '{\"type\":\"doc\"}')", documentId))
                .hasMessageContaining("document_one_published");

        // a new draft starts from the published version
        JsonNode reopened = tree(call(post("/api/admin/lessons/topics/" + t.topicId() + "/draft"), ADMIN, null, 201));
        JsonNode draft = reopened.get("document").get("draft");
        assertThat(draft.get("number").asInt()).isEqualTo(2);
        assertThat(draft.get("baseVersionNumber").asInt()).isEqualTo(1);
        assertThat(draft.get("body").toString()).contains("Version one.");
        assertThat(reopened.get("document").get("published").get("number").asInt()).isEqualTo(1);
        JsonNode one = tree(getAs("/api/admin/lessons/documents/" + documentId + "/versions/1", ADMIN, 200));
        assertThat(one.get("version").get("status").asString()).isEqualTo("PUBLISHED");

        // the topic and its item can't simply be deleted any more
        deleteAs("/api/admin/lessons/topics/" + t.topicId(), ADMIN, 409);
        deleteAs("/api/admin/lessons/nodes/" + t.subtopicId(), ADMIN, 409);
        // the category purge still removes everything
        call(post("/api/admin/lessons/categories/" + t.categoryId() + "/purge"), ADMIN, null, 200);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM content_document", Integer.class)).isZero();
    }

    @Test
    void aTopicWithOnlyADraftIsDeletedWithIt() throws Exception {
        Topic t = topic();
        call(post("/api/admin/lessons/topics/" + t.topicId() + "/draft"), ADMIN, null, 201);
        deleteAs("/api/admin/lessons/topics/" + t.topicId(), ADMIN, 204);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM document_version", Integer.class)).isZero();
    }

    @Test
    void studentsCantReachTheStudio() throws Exception {
        Topic t = topic();
        getAs("/api/admin/lessons/topics/" + t.topicId() + "/document", STUDENT, 403);
        call(post("/api/admin/lessons/topics/" + t.topicId() + "/draft"), STUDENT, null, 403);
        call(multipart("/api/admin/lessons/categories/" + t.categoryId() + "/media")
                .file(new MockMultipartFile("file", "a.png", "image/png", png())), STUDENT, null, 403);
    }

    private String upload(UUID categoryId, byte[] bytes, String name, int expected) throws Exception {
        MockHttpServletResponse r = call(multipart("/api/admin/lessons/categories/" + categoryId + "/media")
                .file(new MockMultipartFile("file", name, "application/octet-stream", bytes)), ADMIN, null, expected);
        return expected == 201 ? read(r, "$.key") : null;
    }

    private static byte[] png() throws Exception {
        BufferedImage image = new BufferedImage(40, 30, BufferedImage.TYPE_INT_ARGB);
        image.setRGB(3, 3, 0xff00ff00);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }
}
