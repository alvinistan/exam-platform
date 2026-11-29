package com.leenex.exam.knowledge.bank;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.leenex.exam.knowledge.FakeAi;
import com.leenex.exam.knowledge.FakeCatalog;
import com.leenex.exam.knowledge.KnowledgeTestSupport;
import com.leenex.exam.knowledge.documents.TestFiles;
import com.leenex.exam.knowledge.jobs.JobRunner;
import com.leenex.exam.knowledge.jobs.JobStore;
import com.leenex.exam.knowledge.jobs.JobsForTests;
import com.leenex.exam.platform.security.TestTokens;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.json.JsonMapper;

/** Sending checked AI drafts to the question bank (AI extension Phase 9). */
class SendTests extends KnowledgeTestSupport {

    private final UUID adminId = UUID.randomUUID();
    private final String admin = "Bearer " + TestTokens.admin(adminId);
    private final String topicId = UUID.randomUUID().toString();
    private String requestId;

    @Autowired
    JobStore jobs;

    @Autowired
    JobRunner runner;

    @Autowired
    CatalogClient catalog;

    private static final String QUESTIONS = """
            {"question": "Where does photosynthesis take place in a leaf cell?",
             "options": ["nucleus", "chloroplast", "cell wall", "vacuole"], "correct": "B",
             "explanation": "Photosynthesis takes place in the chloroplast.", "keyPoints": ["Chloroplasts"],
             "difficulty": "SIMPLE", "evidence": ["E1"]},
            {"question": "Which gas is released as a by-product of photosynthesis?",
             "options": ["carbon dioxide", "oxygen", "nitrogen", "water vapour"], "correct": "B",
             "explanation": "Oxygen is released as a by-product.", "difficulty": "SIMPLE", "evidence": ["E1"]}""";

    @BeforeEach
    void setUp() throws Exception {
        resetAi();
        catalog.forgetToken();
        cleanLibrary();
        String curriculumId = JsonPath.read(send("/api/admin/ai/curricula",
                "{\"board\": \"Cambridge International\", \"level\": \"IGCSE\", \"subject\": \"Biology\", \"subjectCode\": \"0610\"}")
                .andReturn().getResponse().getContentAsString(), "$.id");
        String details = """
                {"curriculumId": "%s", "title": "Biology Coursebook", "type": "TEXTBOOK", "source": "Publisher", "licence": "School"}"""
                .formatted(curriculumId);
        String m = JsonPath.read(mvc.perform(multipart("/api/admin/ai/materials")
                        .file(new MockMultipartFile("details", "", MediaType.APPLICATION_JSON_VALUE,
                                details.getBytes(StandardCharsets.UTF_8)))
                        .file(new MockMultipartFile("file", "book.pdf", "application/octet-stream", TestFiles.pdf(List.of(
                                List.of("Photosynthesis takes place in the chloroplast of leaf cells.",
                                        "Oxygen is released as a by-product of photosynthesis."),
                                List.of("Respiration releases energy from glucose in every living cell.")),
                                List.of(new TestFiles.Mark(1, "Chapter 8 Photosynthesis", 1),
                                        new TestFiles.Mark(1, "Chapter 9 Respiration", 2)))))
                        .header("Authorization", admin))
                .andReturn().getResponse().getContentAsString(), "$.id");
        runJobs();
        mvc.perform(post("/api/admin/ai/materials/{id}/sections/approve-proposed", m).header("Authorization", admin));
        mvc.perform(post("/api/admin/ai/materials/{id}/approve", m).header("Authorization", admin)).andExpect(status().isOk());
        runJobs();
        String topic = jdbc.queryForObject("SELECT id::text FROM knowledge_node WHERE name = 'Chapter 8 Photosynthesis'",
                String.class);
        String writer = model("GEMINI", "gemini-test", "Gemini");
        String checker = model("OPENAI", "gpt-test", "GPT");
        task("GENERATION", writer);
        task("VALIDATION", checker);

        FakeAi.answer("/gemini/models/gemini-test:generateContent", r -> gemini("{\"questions\": [" + QUESTIONS + "]}"));
        requestId = JsonPath.read(send("/api/admin/ai/generation", """
                {"nodeId": "%s", "mode": "NEW", "count": 2, "difficulty": "SIMPLE"}""".formatted(topic))
                .andReturn().getResponse().getContentAsString(), "$.request.id");
        runJobs();
        // the checker agrees on the first question and disagrees on the second
        FakeAi.answer("/openai/chat/completions", r -> chat(r.body().toString().contains("Which gas")
                ? "{\"answer\": \"A\", \"supported\": true, \"quote\": \"Oxygen is released as a by-product\", \"issues\": []}"
                : "{\"answer\": \"B\", \"supported\": true, \"quote\": \"takes place in the chloroplast of leaf cells\","
                        + " \"confidence\": \"HIGH\", \"issues\": []}"));
        send("/api/admin/ai/generation/" + requestId + "/check", "{\"scope\": \"ALL\"}").andExpect(status().isAccepted());
        runJobs();
    }

    private void runJobs() {
        while (JobsForTests.runQueued(jobs, runner) > 0) {
            // reading, indexing, graph, writing, checking
        }
    }

    private ResultActions send(String path, String body) throws Exception {
        return mvc.perform(post(path).header("Authorization", admin).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private String model(String provider, String model, String name) throws Exception {
        return JsonPath.read(send("/api/admin/ai/models", """
                {"provider": "%s", "model": "%s", "displayName": "%s", "forText": true, "free": true}"""
                .formatted(provider, model, name)).andReturn().getResponse().getContentAsString(), "$.id");
    }

    private void task(String task, String modelId) throws Exception {
        mvc.perform(put("/api/admin/ai/settings/tasks/" + task).header("Authorization", admin).header("If-Match", "0")
                .contentType(MediaType.APPLICATION_JSON).content("{\"modelId\": \"" + modelId + "\"}")).andExpect(status().isOk());
    }

    private static FakeAi.Reply gemini(String text) {
        return new FakeAi.Reply(200, JsonMapper.shared().writeValueAsString(Map.of(
                "candidates", List.of(Map.of("content", Map.of("parts", List.of(Map.of("text", text))))),
                "usageMetadata", Map.of("promptTokenCount", 900, "candidatesTokenCount", 100))));
    }

    private static FakeAi.Reply chat(String text) {
        return new FakeAi.Reply(200, JsonMapper.shared().writeValueAsString(Map.of(
                "choices", List.of(Map.of("message", Map.of("content", text))),
                "usage", Map.of("prompt_tokens", 700, "completion_tokens", 120))));
    }

    private String question(String start) {
        return jdbc.queryForObject("SELECT id::text FROM generated_question WHERE question LIKE ?", String.class, start + "%");
    }

    private String sendBody(String bank) {
        return "{\"topicId\": \"" + topicId + "\", \"bank\": \"" + bank + "\"}";
    }

    @Test
    void onlyReadyDraftsAreSentWithTheirProvenance() throws Exception {
        mvc.perform(get("/api/admin/ai/question-bank/status").header("Authorization", admin))
                .andExpect(jsonPath("$.configured").value(true));
        mvc.perform(get("/api/admin/ai/generation/" + requestId).header("Authorization", admin))
                .andExpect(jsonPath("$.questions[0].sendBlocker").doesNotExist())
                .andExpect(jsonPath("$.questions[1].sendBlocker").value("The two models disagree. Decide the answer first."));

        send("/api/admin/ai/generation/" + requestId + "/send", sendBody("MAIN"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sent").value(1))
                .andExpect(jsonPath("$.skipped[0].reason").value("The two models disagree. Decide the answer first."))
                .andExpect(jsonPath("$.detail.questions[0].status").value("SENT"))
                .andExpect(jsonPath("$.detail.questions[0].sentBank").value("MAIN"))
                .andExpect(jsonPath("$.detail.questions[0].sendBlocker").value("Already in the question bank."));

        FakeCatalog.Request token = FakeCatalog.requests().getFirst();
        assertThat(token.path()).isEqualTo("/oauth2/token");
        assertThat(token.body()).contains("grant_type=client_credentials").contains("scope=catalog.ai-drafts");
        assertThat(new String(Base64.getDecoder().decode(token.authorization().substring(6))))
                .isEqualTo("knowledge-service:" + FakeCatalog.SECRET);
        FakeCatalog.Request d = FakeCatalog.drafts().getFirst();
        assertThat(d.authorization()).isEqualTo("Bearer catalog-token");
        assertThat(d.json().path("generatedQuestionId").asString()).isEqualTo(question("Where does"));
        assertThat(d.json().path("topicId").asString()).isEqualTo(topicId);
        assertThat(d.json().path("sentBy").asString()).isEqualTo(adminId.toString());
        assertThat(d.json().path("correct").asString()).isEqualTo("B");
        assertThat(d.json().path("checkStatus").asString()).isEqualTo("PASS");
        assertThat(d.json().path("answerSource").asString()).isEqualTo("WRITER");
        assertThat(d.json().path("writerModel").asString()).isEqualTo("Gemini");
        assertThat(d.json().path("writerPrompt").asString()).isEqualTo("generate-mcq-v2");
        assertThat(d.json().path("checkerModel").asString()).isEqualTo("GPT");
        assertThat(d.json().path("checkerPrompt").asString()).isEqualTo("check-mcq-v2");
        assertThat(d.json().path("curriculum").asString()).isEqualTo("Cambridge International · IGCSE · Biology (0610)");
        assertThat(d.json().path("evidence").path(0).path("title").asString()).isEqualTo("Biology Coursebook");

        // a sent draft is owned by the question bank now
        String sent = question("Where does");
        mvc.perform(put("/api/admin/ai/generation/" + requestId + "/questions/" + sent).header("Authorization", admin)
                        .header("If-Match", "1").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\": \"REJECTED\", \"note\": \"x\"}"))
                .andExpect(status().isConflict());

        // after the admin settles the disagreement, the second one can go too (to the Free Public bank)
        String other = question("Which gas");
        mvc.perform(put("/api/admin/ai/generation/" + requestId + "/questions/" + other + "/answer")
                        .header("Authorization", admin).header("If-Match", "0").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"correct\": \"B\", \"note\": \"Page 1 says oxygen.\"}"))
                .andExpect(status().isOk());
        send("/api/admin/ai/generation/" + requestId + "/send",
                "{\"questionIds\": [\"" + other + "\"], \"topicId\": \"" + topicId + "\", \"bank\": \"TRIAL\"}")
                .andExpect(jsonPath("$.sent").value(1))
                .andExpect(jsonPath("$.detail.questions[1].sentBank").value("TRIAL"));
        FakeCatalog.Request second = FakeCatalog.drafts().getLast();
        assertThat(second.json().path("answerSource").asString()).isEqualTo("ADMIN");
        assertThat(second.json().path("answerNote").asString()).isEqualTo("Page 1 says oxygen.");
        assertThat(second.json().path("checkStatus").asString()).isEqualTo("NEEDS_REVIEW");

        // nothing left to send; nothing is sent twice
        send("/api/admin/ai/generation/" + requestId + "/send", sendBody("MAIN")).andExpect(jsonPath("$.sent").value(0));
        assertThat(FakeCatalog.drafts()).hasSize(2);
    }

    @Test
    void aRefusalFromTheQuestionBankIsShownAndNothingIsMarkedSent() throws Exception {
        FakeCatalog.answerDrafts(r -> new FakeCatalog.Reply(400, """
                {"code": "VALIDATION_FAILED", "detail": "One or more fields are invalid.",
                 "errors": [{"field": "topicId", "message": "choose an active topic"}]}"""));
        send("/api/admin/ai/generation/" + requestId + "/send", sendBody("MAIN"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail", containsString("topicId: choose an active topic")));
        FakeCatalog.answerDrafts(r -> new FakeCatalog.Reply(503, "{}"));
        send("/api/admin/ai/generation/" + requestId + "/send", sendBody("MAIN"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.code").value("SERVICE_UNAVAILABLE"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM generated_question WHERE status = 'SENT'", Integer.class))
                .isZero();
        send("/api/admin/ai/generation/" + requestId + "/send", "{\"bank\": \"PUBLIC\", \"topicId\": \"" + topicId + "\"}")
                .andExpect(status().isBadRequest());
    }
}
