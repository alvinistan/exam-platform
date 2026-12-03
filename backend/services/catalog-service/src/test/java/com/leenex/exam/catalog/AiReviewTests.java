package com.leenex.exam.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.leenex.exam.platform.security.PlatformJwt;
import com.leenex.exam.platform.security.TestTokens;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;

/** AI-written drafts from knowledge-service, their review by a person, and publishing (AI extension Phase 9). */
class AiReviewTests extends CatalogTestSupport {

    static final String KNOWLEDGE = TestTokens.builder().subject("knowledge-service").roles(PlatformJwt.ROLE_SERVICE)
            .scope("catalog.ai-drafts").build();
    static final String ASSESSMENT = TestTokens.builder().subject("assessment-service").roles(PlatformJwt.ROLE_SERVICE)
            .scope("catalog.internal").build();
    static final UUID REVIEWER_ID = UUID.randomUUID();
    static final String REVIEWER = TestTokens.reviewer(REVIEWER_ID);
    static final String REVIEW = "/api/review/ai-questions";

    private Map<String, Object> draft(UUID topicId, UUID generatedId, String checkStatus, String answerSource) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("generatedQuestionId", generatedId.toString());
        d.put("requestId", UUID.randomUUID().toString());
        d.put("categoryId", UUID.randomUUID().toString());
        d.put("bank", "MAIN");
        d.put("topicId", topicId.toString());
        d.put("sentBy", ADMIN_ID.toString());
        d.put("question", "Where does photosynthesis take place in a leaf cell?");
        d.put("options", List.of("nucleus", "chloroplast", "cell wall", "vacuole <script>"));
        d.put("correct", "B");
        d.put("explanation", "Photosynthesis takes place in the chloroplast.");
        d.put("keyPoints", List.of("Chloroplasts carry out photosynthesis"));
        d.put("difficulty", "SIMPLE");
        d.put("topicName", "Photosynthesis");
        d.put("curriculum", "Cambridge International · IGCSE · Biology");
        d.put("evidence", List.of(Map.of("title", "Biology Coursebook", "pageFrom", 112, "pageTo", 113)));
        d.put("writerModel", "Gemini 2.5 Flash");
        d.put("writerPrompt", "generate-mcq-v2");
        d.put("checkerModel", "GPT-4.1 mini");
        d.put("checkerPrompt", "check-mcq-v2");
        d.put("checkStatus", checkStatus);
        d.put("checkReasons", List.of());
        d.put("checkerAnswer", "B");
        d.put("checkerQuote", "takes place in the chloroplast");
        d.put("quoteFound", true);
        d.put("answerSource", answerSource);
        return d;
    }

    private UUID send(Map<String, Object> d, int status) throws Exception {
        return UUID.fromString(read(expect(call(post("/internal/ai-drafts"), KNOWLEDGE, d), status), "$.questionId"));
    }

    @Test
    void draftsArriveOnceAsDraftQuestionsWithTheirProvenance() throws Exception {
        Content content = createContent();
        UUID generated = UUID.randomUUID();
        Map<String, Object> d = draft(content.topicId(), generated, "PASS", "WRITER");
        UUID id = send(d, 201);
        assertThat(send(d, 200)).as("sending again finds the same question").isEqualTo(id);

        MockHttpServletResponse q = expect(adminGet("/api/admin/catalog/questions/" + id), 200);
        assertThat((String) read(q, "$.status")).isEqualTo("DRAFT");
        assertThat((String) read(q, "$.bank")).isEqualTo("MAIN");
        assertThat((List<String>) read(q, "$.tags")).containsExactly("ai written");
        assertThat((String) read(q, "$.options[3].bodyHtml")).contains("&lt;script&gt;").doesNotContain("<script>");
        assertThat((Boolean) read(q, "$.options[1].isCorrect")).isTrue();
        assertThat((Integer) read(q, "$.estSeconds")).isEqualTo(45);
        assertThat((String) read(q, "$.createdBy")).isEqualTo(ADMIN_ID.toString());

        MockHttpServletResponse detail = expect(call(get(REVIEW + "/" + id), REVIEWER, null), 200);
        assertThat((String) read(detail, "$.provenance.writerModel")).isEqualTo("Gemini 2.5 Flash");
        assertThat((String) read(detail, "$.provenance.evidence[0].title")).isEqualTo("Biology Coursebook");
        assertThat((String) read(detail, "$.question.stemHtml")).contains("photosynthesis");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog.ai_provenance WHERE generated_question_id = ?",
                Integer.class, generated)).isEqualTo(1);
    }

    static String pngBase64() throws Exception {
        java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(60, 40, java.awt.image.BufferedImage.TYPE_INT_RGB);
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(img, "png", out);
        return java.util.Base64.getEncoder().encodeToString(out.toByteArray());
    }

    @Test
    void labelQuestionsArriveWithTheirPictureAndLabelRevision() throws Exception {
        Content content = createContent();
        UUID annotation = UUID.randomUUID();
        Map<String, Object> d = draft(content.topicId(), UUID.randomUUID(), null, "ADMIN");
        d.put("question", "In the diagram, which letter shows the chloroplast?");
        d.put("options", List.of("A", "B", "C", "D"));
        d.put("writerModel", "Labels by an administrator");
        d.put("writerPrompt", "label-questions-v1");
        d.remove("checkerModel");
        d.remove("checkerPrompt");
        d.remove("checkerAnswer");
        d.remove("checkerQuote");
        d.put("quoteFound", false);
        d.put("image", Map.of("base64", pngBase64(), "alt", "Leaf cell, parts labelled A to D", "annotationId",
                annotation.toString(), "revision", 2));
        UUID id = send(d, 201);
        MockHttpServletResponse q = expect(adminGet("/api/admin/catalog/questions/" + id), 200);
        assertThat((List<String>) read(q, "$.tags")).containsExactly("image labels");
        assertThat((String) read(q, "$.stemMediaAlt")).isEqualTo("Leaf cell, parts labelled A to D");
        assertThat((String) read(q, "$.stemMediaUrl")).isNotBlank();
        MockHttpServletResponse detail = expect(call(get(REVIEW + "/" + id), REVIEWER, null), 200);
        assertThat((String) read(detail, "$.provenance.image.annotationId")).isEqualTo(annotation.toString());
        assertThat((Integer) read(detail, "$.provenance.image.revision")).isEqualTo(2);
        assertThat((String) read(detail, "$.question.stemMediaUrl")).isNotBlank();

        // A picture whose answer didn't come from the labels is refused; so is something that isn't an image.
        Map<String, Object> writer = new java.util.LinkedHashMap<>(d);
        writer.put("generatedQuestionId", UUID.randomUUID().toString());
        writer.put("answerSource", "WRITER");
        writer.put("checkStatus", "PASS");
        expect(call(post("/internal/ai-drafts"), KNOWLEDGE, writer), 400);
        Map<String, Object> notImage = new java.util.LinkedHashMap<>(d);
        notImage.put("generatedQuestionId", UUID.randomUUID().toString());
        notImage.put("image", Map.of("base64", java.util.Base64.getEncoder().encodeToString("hello".getBytes()), "alt", "x",
                "annotationId", annotation.toString(), "revision", 2));
        expect(call(post("/internal/ai-drafts"), KNOWLEDGE, notImage), 400);
    }

    @Test
    void aBookFigureQuestionArrivesWithItsPictureAndACheckedAnswer() throws Exception {
        Content content = createContent();
        UUID figure = UUID.randomUUID();
        Map<String, Object> d = draft(content.topicId(), UUID.randomUUID(), "PASS", "WRITER");
        d.put("question", "Look at Figure 4.7 from the book. Which description matches it?");
        d.put("image", Map.of("base64", pngBase64(), "alt", "Figure 4.7 from Biology 2e", "figureId", figure.toString()));
        UUID id = send(d, 201);
        MockHttpServletResponse q = expect(adminGet("/api/admin/catalog/questions/" + id), 200);
        assertThat((List<String>) read(q, "$.tags")).containsExactly("book figures");
        assertThat((String) read(q, "$.stemMediaUrl")).isNotBlank();
        MockHttpServletResponse detail = expect(call(get(REVIEW + "/" + id), REVIEWER, null), 200);
        assertThat((String) read(detail, "$.provenance.image.figureId")).isEqualTo(figure.toString());

        // a figure question needs a checked answer like any other; a picture can't be both labels and a figure
        Map<String, Object> unchecked = draft(content.topicId(), UUID.randomUUID(), "NEEDS_REVIEW", "WRITER");
        unchecked.put("image", d.get("image"));
        expect(call(post("/internal/ai-drafts"), KNOWLEDGE, unchecked), 400);
        Map<String, Object> both = draft(content.topicId(), UUID.randomUUID(), null, "ADMIN");
        both.put("image", Map.of("base64", pngBase64(), "alt", "x", "figureId", figure.toString(),
                "annotationId", UUID.randomUUID().toString(), "revision", 1));
        expect(call(post("/internal/ai-drafts"), KNOWLEDGE, both), 400);
    }

    @Test
    void onlyTheKnowledgeServiceSendsAndOnlyCheckedAnswersAreAccepted() throws Exception {
        Content content = createContent();
        Map<String, Object> d = draft(content.topicId(), UUID.randomUUID(), "PASS", "WRITER");
        expect(call(post("/internal/ai-drafts"), ASSESSMENT, d), 403);
        expect(call(post("/internal/ai-drafts"), ADMIN, d), 403);
        expect(call(post("/internal/ai-drafts"), KNOWLEDGE,
                draft(content.topicId(), UUID.randomUUID(), "NEEDS_REVIEW", "WRITER")), 400);
        // the administrator settled the answer: accepted
        send(draft(content.topicId(), UUID.randomUUID(), "NEEDS_REVIEW", "ADMIN"), 201);
        Map<String, Object> wrongTopic = draft(UUID.randomUUID(), UUID.randomUUID(), "PASS", "WRITER");
        expect(call(post("/internal/ai-drafts"), KNOWLEDGE, wrongTopic), 400);
    }

    @Test
    void aPersonMustReviewBeforeAnAdministratorPublishes() throws Exception {
        Content content = createContent();
        UUID id = send(draft(content.topicId(), UUID.randomUUID(), "PASS_WITH_WARNINGS", "WRITER"), 201);

        // waiting in the reviewer's queue
        MockHttpServletResponse queue = expect(call(get(REVIEW), REVIEWER, null), 200);
        assertThat((List<String>) read(queue, "$.items[*].questionId")).contains(id.toString());
        // the shortcut from draft straight to published is closed for AI-written questions
        MockHttpServletResponse shortcut = expect(adminPost("/api/admin/catalog/questions/" + id + "/transitions",
                Map.of("to", "PUBLISHED")), 409);
        assertThat(shortcut.getContentAsString()).contains("A person must review it");
        // reviewers can't use the admin area or publish
        expect(call(get("/api/admin/catalog/questions/" + id), REVIEWER, null), 403);
        expect(call(get(REVIEW), STUDENT, null), 403);

        MockHttpServletResponse approved = expect(call(post(REVIEW + "/" + id + "/decision"), REVIEWER,
                Map.of("decision", "APPROVE")), 200);
        assertThat((String) read(approved, "$.question.status")).isEqualTo("REVIEWED");
        assertThat((String) read(approved, "$.provenance.reviewedBy")).isEqualTo(REVIEWER_ID.toString());
        expect(call(post(REVIEW + "/" + id + "/publish"), REVIEWER, null), 403);

        MockHttpServletResponse published = expect(call(post(REVIEW + "/" + id + "/publish"), ADMIN, null), 200);
        assertThat((String) read(published, "$.question.status")).isEqualTo("PUBLISHED");
        assertThat(auditCount("AI_QUESTION_APPROVE", id.toString())).isEqualTo(1);
    }

    @Test
    void sentBackQuestionsNeedAnEditBeforeTheyAreReviewedAgain() throws Exception {
        Content content = createContent();
        UUID id = send(draft(content.topicId(), UUID.randomUUID(), "PASS", "WRITER"), 201);
        expect(call(post(REVIEW + "/" + id + "/decision"), REVIEWER, Map.of("decision", "SEND_BACK")), 400);
        MockHttpServletResponse back = expect(call(post(REVIEW + "/" + id + "/decision"), REVIEWER,
                Map.of("decision", "SEND_BACK", "note", "Option D is not a real organelle name.")), 200);
        assertThat((Boolean) read(back, "$.provenance.needsChanges")).isTrue();
        assertThat((List<String>) read(expect(call(get(REVIEW).param("state", "NEEDS_CHANGES"), REVIEWER, null), 200),
                "$.items[*].questionId")).contains(id.toString());
        expect(call(post(REVIEW + "/" + id + "/decision"), REVIEWER, Map.of("decision", "APPROVE")), 409);

        // an administrator fixes it; it can be reviewed again
        MockHttpServletResponse q = expect(adminGet("/api/admin/catalog/questions/" + id), 200);
        Map<String, Object> input = questionInput(content.topicId(), "MAIN", "Where does photosynthesis happen?");
        expect(adminPut("/api/admin/catalog/questions/" + id, (Integer) read(q, "$.version"), input), 200);
        expect(call(post(REVIEW + "/" + id + "/decision"), REVIEWER, Map.of("decision", "APPROVE")), 200);

        MockHttpServletResponse rejected = expect(call(post(REVIEW + "/" + id + "/decision"), REVIEWER,
                Map.of("decision", "REJECT", "note", "Duplicate of an existing question.")), 200);
        assertThat((String) read(rejected, "$.question.status")).isEqualTo("ARCHIVED");
        assertThat((List<String>) read(expect(call(get(REVIEW).param("state", "REJECTED"), REVIEWER, null), 200),
                "$.items[*].questionId")).contains(id.toString());
    }

    @Test
    void theProvenanceFollowsAQuestionToTheFreePublicBank() throws Exception {
        Content content = createContent();
        UUID id = send(draft(content.topicId(), UUID.randomUUID(), "PASS", "WRITER"), 201);
        MockHttpServletResponse moved = expect(adminPost("/api/admin/catalog/questions/bulk",
                Map.of("questionIds", List.of(id.toString()), "action", "CHANGE_BANK", "bank", "TRIAL")), 200);
        UUID copy = UUID.fromString(((List<String>) read(moved, "$.createdIds")).getFirst());
        MockHttpServletResponse detail = expect(call(get(REVIEW + "/" + copy), REVIEWER, null), 200);
        assertThat((String) read(detail, "$.provenance.bank")).isEqualTo("TRIAL");
        assertThat((String) read(detail, "$.question.bank")).isEqualTo("TRIAL");
        expect(call(get(REVIEW + "/" + id), REVIEWER, null), 404);
        // still needs a person's review in its new bank
        expect(adminPost("/api/admin/catalog/questions/" + copy + "/transitions", Map.of("to", "PUBLISHED")), 409);
    }
}
