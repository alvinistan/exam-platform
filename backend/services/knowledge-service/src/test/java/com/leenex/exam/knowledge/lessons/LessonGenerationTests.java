package com.leenex.exam.knowledge.lessons;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.jayway.jsonpath.JsonPath;
import com.leenex.exam.knowledge.FakeAi;
import com.leenex.exam.knowledge.FakeCatalog;
import com.leenex.exam.knowledge.KnowledgeTestSupport;
import com.leenex.exam.knowledge.jobs.JobRunner;
import com.leenex.exam.knowledge.jobs.JobStore;
import com.leenex.exam.knowledge.jobs.JobsForTests;
import com.leenex.exam.knowledge.packages.TestPackage;
import com.leenex.exam.platform.security.TestTokens;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Learning Phase 8 (DESIGN §5.3): writing a lesson topic with AI from the category's own approved knowledge, with
 * the prompt that applies, frozen texts, output checks, and nothing beyond a request (drafts are content-service's).
 */
class LessonGenerationTests extends KnowledgeTestSupport {

    static final String ADMIN = TestTokens.admin(UUID.randomUUID());
    static final JsonMapper JSON = JsonMapper.shared();
    static final String GENERATE = "/gemini/models/gemini-test:generateContent";
    static final UUID CAMBRIDGE = UUID.randomUUID();
    static final UUID SCHOOL = UUID.randomUUID();
    static final UUID BIOLOGY = UUID.randomUUID();
    static final UUID C01 = UUID.randomUUID();
    static final UUID S01 = UUID.randomUUID();
    static final UUID S02 = UUID.randomUUID();
    static final UUID TOPIC = UUID.randomUUID();
    static final UUID SCHOOL_TOPIC = UUID.randomUUID();
    static final UUID SCHOOL_NODE = UUID.randomUUID();

    @Autowired
    JobStore jobs;
    @Autowired
    JobRunner runner;

    /** What content-service says about the topic's document (its versions, for the reuse check). */
    final AtomicReference<String> document = new AtomicReference<>("null");
    /** The section's blocks. */
    final AtomicReference<String> blocks = new AtomicReference<>(
            "[\"heading\",\"paragraph\",\"list\",\"table\",\"image\",\"equation\",\"callout\",\"summary\",\"question\"]");

    @BeforeEach
    void clean() throws Exception {
        jdbc.update("DELETE FROM lesson_generation_request");
        jdbc.update("DELETE FROM prompt");
        jdbc.update("DELETE FROM knowledge_package");
        resetAi();
        FakeCatalog.answerLessons(r -> {
            String path = r.path();
            if (path.endsWith("/topics/" + TOPIC + "/document")) {
                return new FakeCatalog.Reply(200, topic(TOPIC, S01, "C01-S01", CAMBRIDGE));
            }
            if (path.endsWith("/topics/" + SCHOOL_TOPIC + "/document")) {
                return new FakeCatalog.Reply(200, topic(SCHOOL_TOPIC, SCHOOL_NODE, "C01-S01", SCHOOL));
            }
            if (path.endsWith("/sections")) {
                return new FakeCatalog.Reply(200, "{\"sections\": [{\"key\": \"learn\", \"name\": \"Learn\"}]}");
            }
            if (path.endsWith("/tree")) {
                return new FakeCatalog.Reply(200, path.contains(CAMBRIDGE.toString()) ? tree()
                        : tree().replace(S01.toString(), SCHOOL_NODE.toString()));
            }
            return null;
        });
    }

    String topic(UUID topicId, UUID node, String external, UUID category) {
        return """
                {"topic": {"topicId": "%s", "title": "Core Explanation", "description": "The main ideas.",
                  "nodeId": "%s", "nodeTitle": "Microscope images", "nodeExternalId": "%s", "sectionId": "%s",
                  "sectionKey": "learn", "sectionName": "Learn", "categoryId": "%s", "allowedBlocks": %s},
                 "document": %s, "media": {}}""".formatted(topicId, node, external, UUID.randomUUID(), category,
                blocks.get(), document.get());
    }

    static String tree() {
        return """
                {"levels": [
                   {"depth": 0, "key": "subject", "name": "Subject", "holdsDisplaySettings": false, "holdsSections": false},
                   {"depth": 1, "key": "chapter", "name": "Chapter", "holdsDisplaySettings": true, "holdsSections": false},
                   {"depth": 2, "key": "subtopic", "name": "Subtopic", "holdsDisplaySettings": false, "holdsSections": true}],
                 "nodes": [
                   {"id": "%s", "parentId": null, "depth": 0, "title": "Biology", "externalId": null},
                   {"id": "%s", "parentId": "%s", "depth": 1, "title": "Cell structure", "externalId": "C01"},
                   {"id": "%s", "parentId": "%s", "depth": 2, "title": "Microscope images", "externalId": "C01-S01"},
                   {"id": "%s", "parentId": "%s", "depth": 2, "title": "Magnification", "externalId": "C01-S02"}]}"""
                .formatted(BIOLOGY, C01, BIOLOGY, S01, C01, S02, C01);
    }

    @Test
    void aTopicIsWrittenFromTheCategorysOwnApprovedKnowledge() throws Exception {
        importPackage(CAMBRIDGE);
        String promptId = prompt(CAMBRIDGE, "TARGET_SUBTOPIC", null);

        // no writing model yet: the plan says so, and nothing can start
        JsonNode blocked = tree(call(post("/api/admin/ai/lesson-generations/plan"), Map.of("topicId", TOPIC), 200));
        assertThat(blocked.get("blockedReason").asString()).contains("No model");
        call(post("/api/admin/ai/lesson-generations"), Map.of("topicId", TOPIC), 409);

        writer();
        JsonNode plan = tree(call(post("/api/admin/ai/lesson-generations/plan"), Map.of("topicId", TOPIC), 200));
        assertThat(plan.get("blockedReason").isNull()).isTrue();
        assertThat(plan.get("free").asBoolean()).isTrue();
        JsonNode item = plan.get("items").get(0);
        assertThat(item.get("promptKey").asString()).isEqualTo("learn-page");
        assertThat(item.get("packageLabel").asString()).isEqualTo("cambridge-biology-9700 1.1");
        assertThat(ids(item.get("evidence"))).containsExactly("C01-S01-K001", "C01-S01-K002");

        FakeAi.answer(GENERATE, r -> reply("""
                {"blocks": [
                  {"type": "heading", "level": 2, "text": "Preparing a mount"},
                  {"type": "paragraph", "text": "Place a **thin** specimen flat, then lower the *coverslip*."},
                  {"type": "list", "ordered": true, "items": ["Add a drop of stain", "Lower the coverslip", "Lower the coverslip"]},
                  {"type": "table", "header": ["Step", "Why"], "rows": [["Stain", "Contrast"], ["Stain", "Contrast"]]},
                  {"type": "callout", "tone": "misconception", "text": "More stain isn't always better."},
                  {"type": "question", "kind": "MCQ", "prompt": "Why lower the coverslip at an angle?",
                   "options": [{"text": "To avoid bubbles", "correct": true}, {"text": "To add stain", "correct": false}],
                   "hint": "Think about air."}],
                 "citations": ["C01-S01-K001"], "objectives": ["1.1.1"]}"""));
        JsonNode batch = tree(call(post("/api/admin/ai/lesson-generations"), Map.of("topicId", TOPIC,
                "qualification", "AS"), 202));
        String id = batch.get("requests").get(0).get("id").asString();
        assertThat(batch.get("requests").get(0).get("status").asString()).isEqualTo("QUEUED");
        runJobs();

        JsonNode done = tree(call(get("/api/admin/ai/lesson-generations/" + id), null, 200));
        assertThat(done.get("status").asString()).as(done.toString()).isEqualTo("SUCCEEDED");
        assertThat(done.get("sectionTopicId").asString()).isEqualTo(TOPIC.toString());
        assertThat(done.get("promptVersionNumber").asInt()).isEqualTo(1);
        assertThat(done.get("model").asString()).isEqualTo("gemini-test");
        assertThat(done.get("tokensIn").asInt()).isEqualTo(1500);
        assertThat(ids(done.get("retrievedIds"))).containsExactly("C01-S01-K001", "C01-S01-K002");
        JsonNode doc = done.get("output").get("doc");
        assertThat(doc.get("content")).hasSize(6);
        assertThat(doc.get("content").get(1).get("content").get(1).get("marks").get(0).get("type").asString())
                .isEqualTo("bold");
        assertThat(doc.get("content").get(2).get("content")).hasSize(3); // repeated items are kept
        assertThat(doc.get("content").get(3).get("content")).hasSize(3);
        assertThat(ids(done.get("output").get("citations"))).containsExactly("C01-S01-K001");

        // what the model saw: the frozen texts, the evidence quoted as data, and the output contract
        FakeAi.Request sent = FakeAi.requests().stream().filter(r -> r.path().equals(GENERATE)).findFirst().orElseThrow();
        String all = sent.body().toString();
        assertThat(all).contains("<evidence id=\\\"C01-S01-K001\\\"").contains("Prepare a temporary mount")
                .contains("Core Explanation").contains("Output format (required by the platform)")
                .doesNotContain("C01-S02-K001");
        JsonNode texts = tree(call(get("/api/admin/ai/lesson-generations/" + id + "/prompt"), null, 200));
        assertThat(texts.get("user").asString()).contains("Write the Learn topic “Core Explanation” for C01-S01");
        assertThat(texts.get("system").asString()).contains("AS only");

        JsonNode list = tree(call(get("/api/admin/ai/lesson-generations").param("topicId", TOPIC.toString()), null, 200));
        assertThat(list).hasSize(1);
        // a prompt that has been used can't be deleted any more
        call(delete("/api/admin/ai/prompts/" + promptId), null, 409);
    }

    @Test
    void outputThatFailsTheChecksIsKeptButCantBeUsed() throws Exception {
        importPackage(CAMBRIDGE);
        prompt(CAMBRIDGE, "TARGET_SUBTOPIC", null);
        writer();
        FakeAi.answer(GENERATE, r -> reply("""
                {"blocks": [{"type": "paragraph", "text": "Magnification is image size over actual size."},
                            {"type": "image", "mediaKey": "x.png"},
                            {"type": "heading", "level": 1, "text": "Too big"}],
                 "citations": ["C01-S02-K001", "C09-S01-K001"], "objectives": ["9.9.9"]}"""));
        String id = start(Map.of("topicId", TOPIC, "qualification", "AS"));
        runJobs();
        JsonNode r = tree(call(get("/api/admin/ai/lesson-generations/" + id), null, 200));
        assertThat(r.get("status").asString()).isEqualTo("FAILED_VALIDATION");
        String checks = r.get("validation").toString();
        assertThat(checks).contains("isn’t a block AI may write").contains("level 2, 3 or 4")
                .contains("C01-S02-K001, an A Level record").contains("C09-S01-K001, which wasn’t in the evidence")
                .contains("objective 9.9.9");
        assertThat(r.get("output").get("raw").asString()).contains("Magnification");
        assertThat(r.get("output").has("doc")).isFalse();

        // a reply that isn't JSON
        FakeAi.answer(GENERATE, x -> reply("Sure! Here is your lesson about microscopes."));
        String id2 = start(Map.of("topicId", TOPIC));
        runJobs();
        assertThat(tree(call(get("/api/admin/ai/lesson-generations/" + id2), null, 200)).get("validation").toString())
                .contains("wasn’t one JSON object");

        // blocks the section doesn't allow
        blocks.set("[\"paragraph\"]");
        FakeAi.answer(GENERATE, x -> reply("""
                {"blocks": [{"type": "table", "header": ["a"], "rows": []}], "citations": ["C01-S01-K001"]}"""));
        String id3 = start(Map.of("topicId", TOPIC));
        runJobs();
        assertThat(tree(call(get("/api/admin/ai/lesson-generations/" + id3), null, 200)).get("validation").toString())
                .contains("doesn’t use table blocks");
    }

    @Test
    void scopeQualificationAndCategoryDecideTheEvidence() throws Exception {
        importPackage(CAMBRIDGE);
        writer();
        prompt(CAMBRIDGE, "CROSS_CHAPTER", null);
        JsonNode cross = tree(call(post("/api/admin/ai/lesson-generations/plan"), Map.of("topicId", TOPIC), 200));
        // the subtopic's records, then the linked record from another chapter (a mandatory prerequisite)
        assertThat(ids(cross.get("items").get(0).get("evidence")))
                .containsExactly("C01-S01-K001", "C01-S01-K002", "C02-S01-K001");

        // another category never sees Cambridge's knowledge, even for the same canonical id
        prompt(SCHOOL, "TARGET_SUBTOPIC", null);
        JsonNode school = tree(call(post("/api/admin/ai/lesson-generations/plan"), Map.of("topicId", SCHOOL_TOPIC), 200));
        assertThat(school.get("blockedReason").asString()).contains("No eligible approved knowledge for C01-S01");
        assertThat(school.get("items").get(0).get("evidence")).isEmpty();
        call(post("/api/admin/ai/lesson-generations"), Map.of("topicId", SCHOOL_TOPIC), 409);
        call(post("/api/admin/ai/lesson-generations/plan"), Map.of("topicId", TOPIC, "qualification", "O_LEVEL"), 400);
    }

    @Test
    void reuseIsOfferedFirstAndRequestsCanBeCancelledOrFail() throws Exception {
        importPackage(CAMBRIDGE);
        prompt(CAMBRIDGE, "TARGET_SUBTOPIC", null);
        writer();
        FakeAi.answer(GENERATE, r -> reply("""
                {"blocks": [{"type": "paragraph", "text": "A mount must be flat."}], "citations": ["C01-S01-K001"]}"""));
        String first = start(Map.of("topicId", TOPIC));
        runJobs();

        // version 3 of the topic was made from it and published: generating again needs a confirmation
        document.set("""
                {"id": "%s", "versions": [{"number": 3, "status": "PUBLISHED", "generationRequestIds": ["%s"]}]}"""
                .formatted(UUID.randomUUID(), first));
        MockHttpServletResponse reuse = call(post("/api/admin/ai/lesson-generations"), Map.of("topicId", TOPIC), 409);
        assertThat(reuse.getContentAsString()).contains("\"versionNumber\":3");
        assertThat(tree(call(post("/api/admin/ai/lesson-generations/plan"), Map.of("topicId", TOPIC), 200)).get("reuse"))
                .hasSize(1);

        // a queued request can be cancelled
        String cancelled = start(Map.of("topicId", TOPIC, "confirmReuse", true));
        JsonNode c = tree(call(post("/api/admin/ai/lesson-generations/" + cancelled + "/cancel"), null, 200));
        assertThat(c.get("status").asString()).isEqualTo("CANCELLED");
        runJobs();
        assertThat(tree(call(get("/api/admin/ai/lesson-generations/" + cancelled), null, 200)).get("status").asString())
                .isEqualTo("CANCELLED");

        // a provider that keeps failing: retried, then FAILED with the reason
        FakeAi.answer(GENERATE, r -> new FakeAi.Reply(503, "{\"error\": {\"message\": \"overloaded\"}}"));
        String failing = start(Map.of("topicId", TOPIC, "confirmReuse", true));
        for (int i = 0; i < 4; i++) {
            jdbc.update("UPDATE job SET run_after = now() WHERE status = 'QUEUED'");
            runJobs();
        }
        JsonNode f = tree(call(get("/api/admin/ai/lesson-generations/" + failing), null, 200));
        assertThat(f.get("status").asString()).isEqualTo("FAILED");
        assertThat(f.get("error").isNull()).isFalse();
        call(post("/api/admin/ai/lesson-generations/" + failing + "/cancel"), null, 409);

        call(post("/api/admin/ai/lesson-generations/plan"), Map.of("topicId", TOPIC), 403,
                TestTokens.student(UUID.randomUUID()));
    }

    // ---- helpers

    private void runJobs() {
        while (JobsForTests.runQueued(jobs, runner) > 0) {
            // generation
        }
    }

    String start(Map<String, Object> body) throws Exception {
        return tree(call(post("/api/admin/ai/lesson-generations"), body, 202)).get("requests").get(0).get("id").asString();
    }

    void writer() throws Exception {
        String body = "{\"provider\": \"GEMINI\", \"model\": \"gemini-test\", \"displayName\": \"Gemini free\","
                + " \"forText\": true, \"free\": true}";
        String id = JsonPath.read(call(post("/api/admin/ai/models"), JSON.readTree(body), 201).getContentAsString(), "$.id");
        mvc.perform(put("/api/admin/ai/settings/tasks/GENERATION").header("Authorization", "Bearer " + ADMIN)
                .header("If-Match", "0").contentType(MediaType.APPLICATION_JSON).content("{\"modelId\": \"" + id + "\"}"));
    }

    String prompt(UUID category, String scope, String qualification) throws Exception {
        Map<String, Object> version = new HashMap<>();
        version.put("systemInstruction", "You write Cambridge lessons. {{level_limits}}");
        version.put("userTemplate", "Write the {{section_name}} topic “{{topic_title}}” for {{subtopic_id}}.\n"
                + "{{brief}}\n{{evidence}}");
        version.put("knowledgeScope", scope);
        version.put("qualificationFilter", qualification);
        Map<String, Object> body = new HashMap<>();
        body.put("sectionKey", "learn");
        body.put("key", "learn-page");
        body.put("name", "Learn page");
        body.put("scopeLevel", "CATEGORY");
        body.put("categoryId", category.toString());
        body.put("version", version);
        return tree(call(post("/api/admin/ai/prompts"), body, 201)).get("prompt").get("id").asString();
    }

    void importPackage(UUID category) throws Exception {
        MockHttpServletResponse r = mvc.perform(multipart("/api/admin/ai/packages")
                        .file(new MockMultipartFile("file", "handover.zip", "application/zip", new TestPackage().zip()))
                        .param("categoryId", category.toString()).param("code", "cambridge-biology-9700")
                        .param("name", "Cambridge Biology 9700").header("Authorization", "Bearer " + ADMIN))
                .andReturn().getResponse();
        assertThat(r.getStatus()).as(r.getContentAsString()).isEqualTo(201);
    }

    static FakeAi.Reply reply(String text) {
        return new FakeAi.Reply(200, JSON.writeValueAsString(Map.of(
                "candidates", List.of(Map.of("content", Map.of("parts", List.of(Map.of("text", text))))),
                "usageMetadata", Map.of("promptTokenCount", 1500, "candidatesTokenCount", 600))));
    }

    static List<String> ids(JsonNode array) {
        List<String> out = new java.util.ArrayList<>();
        array.forEach(n -> out.add(n.isString() ? n.asString() : n.get("id").asString()));
        return out;
    }

    JsonNode tree(MockHttpServletResponse r) throws Exception {
        return JSON.readTree(r.getContentAsString());
    }

    MockHttpServletResponse call(AbstractMockHttpServletRequestBuilder<?> request, Object body, int expected)
            throws Exception {
        return call(request, body, expected, ADMIN);
    }

    MockHttpServletResponse call(AbstractMockHttpServletRequestBuilder<?> request, Object body, int expected,
                                 String token) throws Exception {
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(body));
        }
        MockHttpServletResponse r = mvc.perform(request.header("Authorization", "Bearer " + token)).andReturn()
                .getResponse();
        assertThat(r.getStatus()).as(r.getContentAsString()).isEqualTo(expected);
        return r;
    }
}
