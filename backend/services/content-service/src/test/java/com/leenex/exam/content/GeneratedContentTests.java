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

/**
 * Learning Phase 8: AI output goes into a lesson only as a draft, and only output knowledge-service confirms (asked
 * with the admin's own token): it succeeded, for this topic, as lesson blocks. Its provenance is recorded.
 */
class GeneratedContentTests extends ContentTestSupport {

    record Topic(UUID categoryId, UUID subtopicId, String topicId) {
    }

    private Topic topic() throws Exception {
        UUID c = category("chapter", "subject", "chapter", "subtopic");
        UUID subtopic = node(c, node(c, node(c, null, "Biology"), "Cell structure"), "Microscopes");
        String learn = jdbc.queryForObject("SELECT id::text FROM section_definition WHERE category_id = ? AND key = 'learn'",
                String.class, c);
        Map<String, Object> body = new HashMap<>();
        body.put("sectionId", learn);
        body.put("title", "Core Explanation");
        return new Topic(c, subtopic, read(call(post("/api/admin/lessons/nodes/" + subtopic + "/topics"), ADMIN, body,
                201), "$.id"));
    }

    /** A generation as knowledge-service answers it. */
    private String generation(Topic t, String status, String paragraph, String... citations) {
        String id = UUID.randomUUID().toString();
        String output = paragraph == null ? "{\"raw\": \"x\"}" : """
                {"doc": {"type": "doc", "content": [{"type": "paragraph", "content": [{"type": "text", "text": "%s"}]}]},
                 "citations": %s, "objectives": ["1.1.1"], "editorialNote": "Reviewer: no figure yet."}""".formatted(paragraph, json.writeValueAsString(List.of(citations)));
        GENERATIONS.put(id, """
                {"id": "%s", "categoryId": "%s", "sectionTopicId": "%s", "status": "%s", "outputFormat": "LESSON_BLOCKS",
                 "output": %s, "promptId": "%s", "promptVersionId": "%s", "promptVersionNumber": 2,
                 "promptName": "Learn page", "provider": "GEMINI", "model": "gemini-test", "costUsd": 0.0125,
                 "packageCode": "cambridge-biology-9700", "packageVersion": "1.1"}"""
                .formatted(id, t.categoryId(), t.topicId(), status, output, UUID.randomUUID(), UUID.randomUUID()));
        return id;
    }

    private JsonNode use(Topic t, String requestId, String mode, Integer editVersion, int expected) throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("requestId", requestId);
        body.put("mode", mode);
        body.put("editVersion", editVersion);
        return json.readTree(call(post("/api/admin/lessons/topics/" + t.topicId() + "/generated"), ADMIN, body, expected)
                .getContentAsString());
    }

    @Test
    void aiOutputBecomesADraftWithItsProvenance() throws Exception {
        Topic t = topic();
        String first = generation(t, "SUCCEEDED", "A mount must be flat.", "C01-S01-K001");
        JsonNode opened = use(t, first, "NEW_DRAFT", null, 200);
        JsonNode draft = opened.get("document").get("draft");
        assertThat(draft.get("status").asString()).isEqualTo("DRAFT");
        assertThat(draft.get("sourceType").asString()).isEqualTo("AI");
        assertThat(draft.get("body").toString()).contains("A mount must be flat.");
        assertThat(draft.get("generationRequestIds").get(0).asString()).isEqualTo(first);
        assertThat(draft.get("promptRefs").get(0).get("promptName").asString()).isEqualTo("Learn page");
        // the AI's note to the reviewer is kept with the version, never in the lesson (Phase 11)
        assertThat(draft.get("promptRefs").get(0).get("editorialNote").asString()).isEqualTo("Reviewer: no figure yet.");
        assertThat(draft.get("body").toString()).doesNotContain("no figure yet");
        assertThat(draft.get("modelRefs").get(0).get("model").asString()).isEqualTo("gemini-test");
        assertThat(draft.get("knowledgeIds").get(0).asString()).isEqualTo("C01-S01-K001");
        assertThat(draft.get("packageVersion").asString()).isEqualTo("cambridge-biology-9700@1.1");
        assertThat(draft.get("costUsd").decimalValue()).isEqualByComparingTo("0.0125");
        assertThat(opened.get("document").get("events").get(0).get("note").asString()).contains("From AI: Learn page");
        assertThat(opened.get("document").get("versions").get(0).get("generationRequestIds").get(0).asString())
                .isEqualTo(first);
        // knowledge-service was asked with the admin's own token
        assertThat(GENERATION_TOKENS).contains("Bearer " + ADMIN);
        use(t, first, "NEW_DRAFT", null, 409); // one draft at a time

        // a second output added to the end of the draft
        String second = generation(t, "SUCCEEDED", "Lower the coverslip at an angle.", "C01-S01-K002");
        int edit = draft.get("editVersion").asInt();
        use(t, second, "APPEND", edit + 7, 409); // the draft changed since
        JsonNode appended = use(t, second, "APPEND", edit, 200).get("document").get("draft");
        assertThat(appended.get("body").toString()).contains("A mount must be flat.").contains("at an angle");
        assertThat(appended.get("sourceType").asString()).isEqualTo("MIXED");
        assertThat(appended.get("generationRequestIds")).hasSize(2);
        assertThat(appended.get("knowledgeIds").toString()).contains("C01-S01-K001").contains("C01-S01-K002");
        assertThat(appended.get("costUsd").decimalValue()).isEqualByComparingTo("0.025");
        // the same output again adds nothing more to the record
        String documentId = opened.get("document").get("id").asString();
        JsonNode saved = save(documentId, appended.get("editVersion").asInt(), appended.get("body"), List.of(second), 200);
        assertThat(saved.get("generationRequestIds")).hasSize(2);
        assertThat(saved.get("costUsd").decimalValue()).isEqualByComparingTo("0.025");
    }

    @Test
    void onlyConfirmedLessonOutputForThisTopicIsUsed() throws Exception {
        Topic t = topic();
        Topic other = topic();
        use(t, generation(t, "FAILED_VALIDATION", null), "NEW_DRAFT", null, 409);
        use(t, generation(other, "SUCCEEDED", "Elsewhere.", "C01-S01-K001"), "NEW_DRAFT", null, 400);
        use(t, UUID.randomUUID().toString(), "NEW_DRAFT", null, 404);
        String json = generation(t, "SUCCEEDED", "x", "C01-S01-K001");
        GENERATIONS.put(json, GENERATIONS.get(json).replace("\"LESSON_BLOCKS\"", "\"JSON\""));
        use(t, json, "NEW_DRAFT", null, 400);
        use(t, generation(t, "SUCCEEDED", "x", "C01-S01-K001"), "SOMETHING", null, 400);
        call(post("/api/admin/lessons/topics/" + t.topicId() + "/generated"), STUDENT,
                Map.of("requestId", UUID.randomUUID().toString(), "mode", "NEW_DRAFT"), 403);

        // the section's rules apply to AI output as to anything else
        jdbc.update("UPDATE section_definition SET content_types = ARRAY['heading'] WHERE category_id = ? AND key = 'learn'",
                t.categoryId());
        MockHttpServletResponse refused = call(post("/api/admin/lessons/topics/" + t.topicId() + "/generated"), ADMIN,
                Map.of("requestId", generation(t, "SUCCEEDED", "Plain text.", "C01-S01-K001"), "mode", "NEW_DRAFT"), 400);
        assertThat(refused.getContentAsString()).contains("doesn’t use paragraphs");
    }

    @Test
    void outputInsertedInTheEditorIsRecordedWhenTheDraftIsSaved() throws Exception {
        Topic t = topic();
        JsonNode opened = json.readTree(call(post("/api/admin/lessons/topics/" + t.topicId() + "/draft"), ADMIN, null, 201)
                .getContentAsString());
        String documentId = opened.get("document").get("id").asString();
        String request = generation(t, "SUCCEEDED", "Use low power first.", "C01-S01-K002");
        Map<String, Object> body = Map.of("type", "doc", "content", List.of(Map.of("type", "paragraph", "content",
                List.of(Map.of("type", "text", "text", "My intro. Use low power first.")))));
        save(documentId, 0, json.valueToTree(body), List.of(UUID.randomUUID().toString()), 404); // unknown output
        JsonNode saved = save(documentId, 0, json.valueToTree(body), List.of(request), 200);
        assertThat(saved.get("sourceType").asString()).isEqualTo("MIXED");
        assertThat(saved.get("generationRequestIds").get(0).asString()).isEqualTo(request);
        assertThat(saved.get("knowledgeIds").get(0).asString()).isEqualTo("C01-S01-K002");

        // an untouched AI draft becomes MIXED once a person saves a change
        Topic t2 = topic();
        JsonNode ai = use(t2, generation(t2, "SUCCEEDED", "AI text.", "C01-S01-K001"), "NEW_DRAFT", null, 200);
        JsonNode edited = save(ai.get("document").get("id").asString(), ai.get("document").get("draft").get("editVersion")
                .asInt(), json.valueToTree(Map.of("type", "doc", "content", List.of(Map.of("type", "paragraph", "content",
                List.of(Map.of("type", "text", "text", "AI text, edited.")))))), List.of(), 200);
        assertThat(edited.get("sourceType").asString()).isEqualTo("MIXED");
    }

    private JsonNode save(String documentId, int editVersion, JsonNode body, List<String> generated, int expected)
            throws Exception {
        Map<String, Object> in = new HashMap<>();
        in.put("body", body);
        in.put("generationRequestIds", generated);
        return json.readTree(call(put("/api/admin/lessons/documents/" + documentId + "/draft")
                .header("If-Match", "\"" + editVersion + "\""), ADMIN, in, expected).getContentAsString());
    }
}
