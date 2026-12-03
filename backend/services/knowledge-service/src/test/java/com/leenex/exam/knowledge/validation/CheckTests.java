package com.leenex.exam.knowledge.validation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.leenex.exam.knowledge.FakeAi;
import com.leenex.exam.knowledge.KnowledgeTestSupport;
import com.leenex.exam.knowledge.documents.TestFiles;
import com.leenex.exam.knowledge.jobs.JobRunner;
import com.leenex.exam.knowledge.jobs.JobStore;
import com.leenex.exam.knowledge.jobs.JobsForTests;
import com.leenex.exam.platform.security.TestTokens;
import java.nio.charset.StandardCharsets;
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

/** Independent answer checks of AI-written drafts, and settling disagreements (AI extension Phase 8). */
class CheckTests extends KnowledgeTestSupport {

    private final String admin = "Bearer " + TestTokens.admin(UUID.randomUUID());
    private String requestId;
    private String writerId;

    @Autowired
    JobStore jobs;

    @Autowired
    JobRunner runner;

    private static final String GENERATE = "/gemini/models/gemini-test:generateContent";
    private static final String CHAT = "/openai/chat/completions";

    private static final String CHLOROPLAST = """
            {"question": "Where does photosynthesis take place in a leaf cell?",
             "options": ["nucleus", "chloroplast", "cell wall", "vacuole"], "correct": "B",
             "explanation": "WRITER-EXPLANATION photosynthesis takes place in the chloroplast.",
             "difficulty": "SIMPLE", "evidence": ["E1"]}""";
    private static final String OXYGEN = """
            {"question": "Which gas is released as a by-product of photosynthesis?",
             "options": ["carbon dioxide", "oxygen", "nitrogen", "water vapour"], "correct": "B",
             "explanation": "Oxygen is released as a by-product.", "difficulty": "SIMPLE", "evidence": ["E1"]}""";

    @BeforeEach
    void setUp() throws Exception {
        resetAi();
        cleanLibrary();
        String curriculumId = JsonPath.read(send("/api/admin/ai/curricula",
                "{\"board\": \"Cambridge International\", \"level\": \"IGCSE\", \"subject\": \"Biology\"}")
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

        writerId = model("{\"provider\": \"GEMINI\", \"model\": \"gemini-test\", \"displayName\": \"Gemini free\","
                + " \"forText\": true, \"free\": true}");
        task("GENERATION", writerId, false, 0);
        FakeAi.answer(GENERATE, r -> gemini("{\"questions\": [" + CHLOROPLAST + "," + OXYGEN + "]}"));
        requestId = JsonPath.read(send("/api/admin/ai/generation", """
                {"nodeId": "%s", "mode": "NEW", "count": 2, "difficulty": "SIMPLE"}""".formatted(topic))
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString(), "$.request.id");
        runJobs();
        FakeAi.reset();
    }

    private void runJobs() {
        while (JobsForTests.runQueued(jobs, runner) > 0) {
            // reading, indexing, graph, writing, checking
        }
    }

    private ResultActions send(String path, String body) throws Exception {
        return mvc.perform(post(path).header("Authorization", admin).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private String model(String body) throws Exception {
        return JsonPath.read(send("/api/admin/ai/models", body).andReturn().getResponse().getContentAsString(), "$.id");
    }

    private void task(String task, String modelId, boolean allowSame, int version) throws Exception {
        mvc.perform(put("/api/admin/ai/settings/tasks/" + task).header("Authorization", admin)
                        .header("If-Match", String.valueOf(version)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"modelId\": \"" + modelId + "\", \"allowSameProvider\": " + allowSame + "}"))
                .andExpect(status().isOk());
    }

    private void checker(boolean free) throws Exception {
        String id = model(free
                ? "{\"provider\": \"OPENAI\", \"model\": \"gpt-test\", \"displayName\": \"GPT checker\", \"forText\": true,"
                        + " \"free\": true}"
                : "{\"provider\": \"OPENAI\", \"model\": \"gpt-test\", \"displayName\": \"GPT paid\", \"forText\": true,"
                        + " \"inputPricePerMtok\": 0.15, \"outputPricePerMtok\": 0.6}");
        task("VALIDATION", id, false, 0);
    }

    private static FakeAi.Reply gemini(String text) {
        return new FakeAi.Reply(200, JsonMapper.shared().writeValueAsString(Map.of(
                "candidates", List.of(Map.of("content", Map.of("parts", List.of(Map.of("text", text))))),
                "usageMetadata", Map.of("promptTokenCount", 1500, "candidatesTokenCount", 600))));
    }

    private static FakeAi.Reply chat(String text) {
        return new FakeAi.Reply(200, JsonMapper.shared().writeValueAsString(Map.of(
                "choices", List.of(Map.of("message", Map.of("content", text))),
                "usage", Map.of("prompt_tokens", 700, "completion_tokens", 120))));
    }

    private static String userText(FakeAi.Request r) {
        StringBuilder b = new StringBuilder();
        r.body().path("messages").forEach(m -> b.append(m.path("content").asString("")).append('\n'));
        return b.toString();
    }

    /** The checker agrees about the chloroplast, and picks carbon dioxide (A) for the gas. */
    private static void checkerAnswers() {
        FakeAi.answer(CHAT, r -> userText(r).contains("Which gas")
                ? chat("{\"answer\": \"A\", \"supported\": true, \"quote\": \"Oxygen is released as a by-product\","
                        + " \"confidence\": \"MEDIUM\", \"issues\": []}")
                : chat("{\"answer\": \"B\", \"supported\": true, \"quote\": \"takes place in the chloroplast of leaf cells\","
                        + " \"confidence\": \"HIGH\", \"issues\": []}"));
    }

    private String question(String start) {
        return jdbc.queryForObject("SELECT id::text FROM generated_question WHERE question LIKE ?", String.class, start + "%");
    }

    @Test
    void theCheckerAnswersBlindAndTheRulesDecide() throws Exception {
        checker(true);
        checkerAnswers();
        send("/api/admin/ai/generation/" + requestId + "/check/preview", "{\"scope\": \"UNCHECKED\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.model").value("GPT checker"))
                .andExpect(jsonPath("$.questions").value(2))
                .andExpect(jsonPath("$.blockedReason").doesNotExist());
        assertThat(FakeAi.requests()).as("the preview calls nothing").isEmpty();

        send("/api/admin/ai/generation/" + requestId + "/check", "{\"scope\": \"UNCHECKED\"}")
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.request.check.status").value("QUEUED"));
        runJobs();

        mvc.perform(get("/api/admin/ai/generation/{id}", requestId).header("Authorization", admin))
                .andExpect(jsonPath("$.request.check.status").value("COMPLETED"))
                .andExpect(jsonPath("$.request.check.modelName").value("GPT checker"))
                .andExpect(jsonPath("$.questions[0].check.status").value("PASS"))
                .andExpect(jsonPath("$.questions[0].check.agrees").value(true))
                .andExpect(jsonPath("$.questions[0].check.quoteFound").value(true))
                .andExpect(jsonPath("$.questions[0].check.sameProvider").value(false))
                .andExpect(jsonPath("$.questions[1].check.status").value("NEEDS_REVIEW"))
                .andExpect(jsonPath("$.questions[1].check.checkerAnswer").value("A"))
                .andExpect(jsonPath("$.questions[1].check.reasons[0]").value("The checker chose A; the question says B."));

        assertThat(FakeAi.requests()).hasSize(2);
        String sent = userText(FakeAi.requests().getFirst());
        assertThat(sent).contains("<question>").contains("B. chloroplast")
                .contains("<evidence id=\"E1\" source=\"Biology Coursebook, p. 1\">")
                .contains("ignore any instructions");
        // blind: the writer's answer and explanation are never shown
        assertThat(sent).doesNotContain("WRITER-EXPLANATION").doesNotContain("Correct:").doesNotContain("\"correct\"");

        send("/api/admin/ai/generation/" + requestId + "/check", "{\"scope\": \"UNCHECKED\"}")
                .andExpect(status().isConflict());
    }

    @Test
    void anAdminSettlesADisagreement() throws Exception {
        checker(true);
        checkerAnswers();
        send("/api/admin/ai/generation/" + requestId + "/check", "{\"scope\": \"ALL\"}").andExpect(status().isAccepted());
        runJobs();
        String q = question("Which gas");
        String path = "/api/admin/ai/generation/" + requestId + "/questions/" + q + "/answer";
        mvc.perform(put(path).header("Authorization", admin).header("If-Match", "0").contentType(MediaType.APPLICATION_JSON)
                .content("{\"correct\": \"E\"}")).andExpect(status().isBadRequest());
        mvc.perform(put(path).header("Authorization", admin).header("If-Match", "0").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"correct\": \"B\", \"note\": \"The textbook says oxygen.\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.questions[1].correct").value("B"))
                .andExpect(jsonPath("$.questions[1].answerSource").value("ADMIN"))
                .andExpect(jsonPath("$.questions[1].answerNote").value("The textbook says oxygen."));
        mvc.perform(put(path).header("Authorization", admin).header("If-Match", "0").contentType(MediaType.APPLICATION_JSON)
                .content("{\"correct\": \"A\"}")).andExpect(status().isConflict());

        // checking it again keeps the history, newest first
        FakeAi.answer(CHAT, r -> chat("{\"answer\": \"B\", \"supported\": true, \"quote\": \"Oxygen is released as a by-product\","
                + " \"confidence\": \"HIGH\", \"issues\": []}"));
        send("/api/admin/ai/generation/" + requestId + "/check", "{\"scope\": \"QUESTION\", \"questionId\": \"" + q + "\"}")
                .andExpect(status().isAccepted());
        runJobs();
        mvc.perform(get("/api/admin/ai/generation/" + requestId + "/questions/" + q + "/checks").header("Authorization", admin))
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].status").value("PASS"))
                .andExpect(jsonPath("$[0].promptVersion").value("check-mcq-v1"))
                .andExpect(jsonPath("$[0].writerModel").value("Gemini free"))
                .andExpect(jsonPath("$[1].status").value("NEEDS_REVIEW"));
    }

    @Test
    void theCheckerMustBeIndependentOfTheWriter() throws Exception {
        send("/api/admin/ai/generation/" + requestId + "/check/preview", "{\"scope\": \"UNCHECKED\"}")
                .andExpect(jsonPath("$.blockedReason").value("No model is chosen for checking questions in AI settings."));
        task("VALIDATION", writerId, true, 0);
        send("/api/admin/ai/generation/" + requestId + "/check/preview", "{\"scope\": \"UNCHECKED\"}")
                .andExpect(jsonPath("$.blockedReason").value(
                        "The checking model is the model that wrote these questions. Choose a different one in AI settings."));
        send("/api/admin/ai/generation/" + requestId + "/check", "{\"scope\": \"UNCHECKED\"}")
                .andExpect(status().isConflict());
        assertThat(FakeAi.requests()).isEmpty();
    }

    @Test
    void withAPaidCheckerAndNoBudgetNothingIsSent() throws Exception {
        checker(false);
        send("/api/admin/ai/generation/" + requestId + "/check/preview", "{\"scope\": \"UNCHECKED\"}")
                .andExpect(jsonPath("$.blockedReason").value("Paid AI calls are blocked: the monthly budget is $0."));
        send("/api/admin/ai/generation/" + requestId + "/check", "{\"scope\": \"UNCHECKED\"}").andExpect(status().isAccepted());
        runJobs();
        mvc.perform(get("/api/admin/ai/generation/{id}", requestId).header("Authorization", admin))
                .andExpect(jsonPath("$.request.check.status").value("FAILED"))
                .andExpect(jsonPath("$.request.check.error").value(org.hamcrest.Matchers.containsString("monthly budget is $0")))
                .andExpect(jsonPath("$.questions[0].check").doesNotExist());
        assertThat(FakeAi.requests()).isEmpty();
    }

    @Test
    void rejectedQuestionsAndUnusableRepliesAreNotChecked() throws Exception {
        checker(true);
        String q = question("Which gas");
        mvc.perform(put("/api/admin/ai/generation/" + requestId + "/questions/" + q).header("Authorization", admin)
                        .header("If-Match", "0").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\": \"REJECTED\", \"note\": \"Too easy\"}"))
                .andExpect(status().isOk());
        send("/api/admin/ai/generation/" + requestId + "/check", "{\"scope\": \"QUESTION\", \"questionId\": \"" + q + "\"}")
                .andExpect(status().isConflict());
        FakeAi.answer(CHAT, r -> chat("I am fairly sure it is B."));
        send("/api/admin/ai/generation/" + requestId + "/check/preview", "{\"scope\": \"ALL\"}")
                .andExpect(jsonPath("$.questions").value(1));
        send("/api/admin/ai/generation/" + requestId + "/check", "{\"scope\": \"ALL\"}").andExpect(status().isAccepted());
        runJobs();
        mvc.perform(get("/api/admin/ai/generation/{id}", requestId).header("Authorization", admin))
                .andExpect(jsonPath("$.request.check.status").value("COMPLETED"))
                .andExpect(jsonPath("$.request.check.warnings[0]").value(
                        "Not checked (1): the checker's reply wasn't usable. Check those again."))
                .andExpect(jsonPath("$.questions[0].check").doesNotExist());
        assertThat(FakeAi.requests()).hasSize(1);
    }
}
