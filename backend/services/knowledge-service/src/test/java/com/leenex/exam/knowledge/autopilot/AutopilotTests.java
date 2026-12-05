package com.leenex.exam.knowledge.autopilot;

import static org.assertj.core.api.Assertions.assertThat;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.json.JsonMapper;

/** Book autopilot: a book becomes an exam whose checked questions wait in the banks for review. */
class AutopilotTests extends KnowledgeTestSupport {

    private final String admin = "Bearer " + TestTokens.admin(UUID.randomUUID());
    private String materialId;
    private String curriculumId;
    private final AtomicInteger written = new AtomicInteger();

    @Autowired
    JobStore jobs;

    @Autowired
    JobRunner runner;

    private static final String GENERATE = "/gemini/models/gemini-test:generateContent";
    private static final String CHAT = "/openai/chat/completions";
    private static final Pattern EVIDENCE = Pattern.compile("<evidence id=\"(E\\d+)\"[^>]*>\\n([^\\n]+)");

    @BeforeEach
    void setUp() throws Exception {
        resetAi();
        cleanLibrary();
        jdbc.update("DELETE FROM autopilot_run");
        curriculumId = JsonPath.read(send("/api/admin/ai/curricula",
                "{\"board\": \"OpenStax\", \"level\": \"College\", \"subject\": \"Biology\"}")
                .andReturn().getResponse().getContentAsString(), "$.id");
        String details = """
                {"curriculumId": "%s", "title": "Biology 2e", "type": "TEXTBOOK", "source": "OpenStax", "licence": "CC BY-NC-SA"}"""
                .formatted(curriculumId);
        materialId = JsonPath.read(mvc.perform(multipart("/api/admin/ai/materials")
                        .file(new MockMultipartFile("details", "", MediaType.APPLICATION_JSON_VALUE,
                                details.getBytes(StandardCharsets.UTF_8)))
                        .file(new MockMultipartFile("file", "book.pdf", "application/octet-stream", TestFiles.pdf(List.of(
                                List.of("This chapter is about how plants make food."),
                                List.of("Photosynthesis takes place in the chloroplast of leaf cells.",
                                        "Chlorophyll absorbs light energy for the light reactions.", TestFiles.PICTURE,
                                        "Figure 8.1 A leaf cell holds many green chloroplasts."),
                                List.of("1. Where does photosynthesis happen? a. roots b. leaves", TestFiles.PICTURE,
                                        "Figure 8.2 A root hair cell takes in water from the soil."),
                                List.of("Respiration releases energy from glucose in every living cell.",
                                        "Aerobic respiration takes place inside the mitochondria.", TestFiles.PICTURE,
                                        "Figure 9.1 Mitochondria have a folded inner membrane."),
                                List.of("Glycolysis happens in the cytoplasm before the mitochondria.", TestFiles.PICTURE,
                                        "Figure 9.2 Glycolysis splits glucose into two pyruvate molecules."),
                                List.of("Yeast can live without oxygen for a while.", TestFiles.PICTURE,
                                        "Figure 9.3 Yeast cells ferment sugar into ethanol and carbon dioxide.")),
                                List.of(new TestFiles.Mark(1, "Chapter 8 Photosynthesis", 1),
                                        new TestFiles.Mark(2, "Introduction", 1),
                                        new TestFiles.Mark(2, "8.1 The light reactions", 2),
                                        new TestFiles.Mark(2, "Review Questions", 3),
                                        new TestFiles.Mark(1, "Chapter 9 Respiration", 4)))))
                        .header("Authorization", admin))
                .andReturn().getResponse().getContentAsString(), "$.id");
        runJobs();
        mvc.perform(post("/api/admin/ai/materials/{id}/sections/approve-proposed", materialId).header("Authorization", admin));
        mvc.perform(post("/api/admin/ai/materials/{id}/approve", materialId).header("Authorization", admin))
                .andExpect(status().isOk());
        runJobs();
        task("GENERATION", model("{\"provider\": \"GEMINI\", \"model\": \"gemini-test\", \"displayName\": \"Gemini free\","
                + " \"forText\": true, \"free\": true}"));
        FakeAi.answer(GENERATE, this::writer);
        FakeAi.answer(CHAT, AutopilotTests::checker);
    }

    @Test
    void aBookBecomesAnExamWithCheckedQuestionsInBothBanks() throws Exception {
        checker();
        send("/api/admin/ai/autopilot/preview", "{\"materialId\": \"%s\", \"settings\": %s}".formatted(materialId, SETTINGS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.chapters").value(2))
                .andExpect(jsonPath("$.topics").value(2))
                .andExpect(jsonPath("$.questions").value(10))
                .andExpect(jsonPath("$.free").value(true))
                .andExpect(jsonPath("$.blockers").isEmpty())
                .andExpect(jsonPath("$.plan[0].chapter").value("Photosynthesis"))
                .andExpect(jsonPath("$.plan[0].topic").value("The light reactions"))
                .andExpect(jsonPath("$.plan[1].topic").value("Respiration"));
        assertThat(FakeAi.requests()).as("the preview calls nothing").isEmpty();
        assertThat(FakeCatalog.requests()).as("and creates nothing").isEmpty();

        String run = JsonPath.read(send("/api/admin/ai/autopilot", """
                {"materialId": "%s", "newCategoryName": "OpenStax Biology", "examTitle": "Biology 2e practice",
                 "settings": %s}""".formatted(materialId, SETTINGS))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.run.status").value("RUNNING"))
                .andExpect(jsonPath("$.totals.topics").value(2))
                .andReturn().getResponse().getContentAsString(), "$.run.id");

        // the catalogue side was made with the admin's own sign-in
        assertThat(FakeCatalog.admin("categories")).singleElement().satisfies(r -> {
            assertThat(r.authorization()).isEqualTo(admin);
            assertThat(r.json().path("name").asString()).isEqualTo("OpenStax Biology");
            assertThat(r.json().path("slug").asString()).matches("openstax-biology-[0-9a-f]{5}");
        });
        assertThat(FakeCatalog.admin("subjects")).singleElement()
                .satisfies(r -> assertThat(r.json().path("title").asString()).isEqualTo("Biology"));
        assertThat(FakeCatalog.admin("exams")).singleElement()
                .satisfies(r -> assertThat(r.json().path("title").asString()).isEqualTo("Biology 2e practice"));
        assertThat(FakeCatalog.admin("modules")).extracting(r -> r.json().path("title").asString())
                .containsExactly("Photosynthesis", "Respiration");
        assertThat(FakeCatalog.admin("topics")).extracting(r -> r.json().path("title").asString())
                .containsExactly("The light reactions", "Respiration");
        assertThat(jdbc.queryForObject("SELECT category_id IS NOT NULL FROM curriculum WHERE id = ?::uuid", Boolean.class,
                curriculumId)).as("the curriculum joins the new category").isTrue();

        runJobs();

        mvc.perform(get("/api/admin/ai/autopilot/{id}", run).header("Authorization", admin))
                .andExpect(jsonPath("$.run.status").value("COMPLETED"))
                .andExpect(jsonPath("$.totals.done").value(2))
                .andExpect(jsonPath("$.totals.written").value(10))
                .andExpect(jsonPath("$.totals.sentPublic").value(2))
                .andExpect(jsonPath("$.totals.sentMain").value(8))
                .andExpect(jsonPath("$.topics[0].stage").value("DONE"))
                .andExpect(jsonPath("$.topics[0].requestIds.length()").value(3));
        List<FakeCatalog.Request> drafts = FakeCatalog.drafts();
        assertThat(drafts).hasSize(10);
        assertThat(drafts).filteredOn(d -> d.json().path("bank").asString().equals("TRIAL")).hasSize(2);
        assertThat(drafts).extracting(d -> d.json().path("difficulty").asString())
                .containsOnly("SIMPLE", "MEDIUM", "HARD");
        assertThat(drafts.stream().filter(d -> d.json().path("difficulty").asString().equals("SIMPLE")).count()).isEqualTo(4);
        // nothing was written from the chapter's own review questions
        assertThat(FakeAi.requests()).noneMatch(r -> userText(r).contains("a. roots b. leaves"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM generation_request WHERE target_reason = 'OTHER'", Integer.class))
                .isEqualTo(6);
    }

    @Test
    void picturesFromTheBooksFiguresBecomeCheckedPictureQuestions() throws Exception {
        checker();
        send("/api/admin/ai/autopilot/preview", "{\"materialId\": \"%s\", \"settings\": %s}"
                .formatted(materialId, FIGURE_SETTINGS))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.notes[?(@ =~ /.*picture question.*/)]").isNotEmpty());
        String run = JsonPath.read(send("/api/admin/ai/autopilot", """
                {"materialId": "%s", "newCategoryName": "OpenStax Biology", "examTitle": "Biology 2e pictures",
                 "settings": %s}""".formatted(materialId, FIGURE_SETTINGS))
                .andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString(), "$.run.id");
        runJobs();

        assertThat(jdbc.queryForList("SELECT label FROM document_figure ORDER BY label", String.class))
                .as("one figure per captioned page").containsExactly("8.1", "8.2", "9.1", "9.2", "9.3");
        mvc.perform(get("/api/admin/ai/autopilot/{id}", run).header("Authorization", admin))
                .andExpect(jsonPath("$.run.status").value("COMPLETED"))
                .andExpect(jsonPath("$.totals.written").value(5))
                .andExpect(jsonPath("$.topics[0].requestIds.length()").value(2));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM generation_request", Integer.class))
                .as("each topic's writing started once").isEqualTo(4);
        List<FakeCatalog.Request> pictures = FakeCatalog.drafts().stream()
                .filter(d -> d.json().path("question").asString().startsWith("Look at Figure")).toList();
        // Figure 8.2 is on the chapter's own review questions page, which isn't indexed: nothing could check it
        assertThat(pictures).extracting(d -> d.json().path("question").asString()).containsExactlyInAnyOrder(
                "Look at Figure 8.1 from the book. Which description matches it?",
                "Look at Figure 9.1 from the book. Which description matches it?",
                "Look at Figure 9.2 from the book. Which description matches it?");
        assertThat(pictures).allSatisfy(d -> {
            assertThat(d.json().path("image").path("figureId").asString()).isNotBlank();
            assertThat(d.json().path("image").path("base64").asString()).isNotBlank();
            assertThat(d.json().path("image").path("alt").asString()).startsWith("Figure ");
            assertThat(d.json().path("options").size()).isEqualTo(4);
        });
        String figure = jdbc.queryForObject("SELECT id::text FROM document_figure WHERE label = '8.1'", String.class);
        byte[] png = mvc.perform(get("/api/admin/ai/figures/{id}/image", figure).header("Authorization", admin))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        assertThat(png).startsWith(0x89, 'P', 'N', 'G');
        mvc.perform(get("/api/admin/ai/materials/{id}/figures", materialId).header("Authorization", admin))
                .andExpect(jsonPath("$.length()").value(5))
                .andExpect(jsonPath("$[0].caption").value("A leaf cell holds many green chloroplasts."));
        mvc.perform(get("/api/admin/ai/figures/{id}/image", figure)
                        .header("Authorization", "Bearer " + TestTokens.student(UUID.randomUUID())))
                .andExpect(status().isForbidden());
    }

    @Test
    void itWontStartWithoutACheckerAndCreatesNothing() throws Exception {
        send("/api/admin/ai/autopilot", """
                {"materialId": "%s", "newCategoryName": "OpenStax Biology", "examTitle": "Biology 2e practice",
                 "settings": %s}""".formatted(materialId, SETTINGS))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.blockers[0]").value("Choose a model for checking answers in AI settings."));
        assertThat(FakeCatalog.requests()).isEmpty();
        send("/api/admin/ai/autopilot/preview", "{\"materialId\": \"%s\", \"settings\": {\"perTopic\": 5, \"simple\": 50,"
                + " \"medium\": 40, \"hard\": 20, \"publicPercent\": 20}}".formatted(materialId))
                .andExpect(status().isBadRequest());
    }

    @Test
    void aRunCanBeCancelledAndWhatWasSentStays() throws Exception {
        checker();
        String run = JsonPath.read(send("/api/admin/ai/autopilot", """
                {"materialId": "%s", "newCategoryName": "OpenStax Biology", "examTitle": "Biology 2e practice",
                 "settings": %s}""".formatted(materialId, SETTINGS)).andReturn().getResponse().getContentAsString(), "$.run.id");
        send("/api/admin/ai/autopilot/" + run + "/cancel", "{}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.run.status").value("CANCELLED"));
        runJobs();
        mvc.perform(get("/api/admin/ai/autopilot/{id}", run).header("Authorization", admin))
                .andExpect(jsonPath("$.run.status").value("CANCELLED"));
        assertThat(FakeCatalog.drafts()).isEmpty();
    }

    private static final String FIGURE_SETTINGS = """
            {"perTopic": 1, "simple": 100, "medium": 0, "hard": 0, "publicPercent": 0, "figures": 2}""";

    private static final String SETTINGS = """
            {"perTopic": 5, "simple": 40, "medium": 40, "hard": 20, "publicPercent": 20}""";

    /** Runs queued jobs, including the autopilot coming back after its pause, until nothing is left. */
    private void runJobs() {
        for (int round = 0; round < 200; round++) {
            while (JobsForTests.runQueued(jobs, runner) > 0) {
                // reading, indexing, graph, writing, checking, autopilot steps
            }
            if (jdbc.update("UPDATE job SET run_after = now() WHERE status = 'QUEUED' AND run_after > now()") == 0) {
                return;
            }
        }
        throw new AssertionError("jobs never finished");
    }

    /** Writes the asked number of questions from the first evidence sentence, each one different, answer B. */
    private FakeAi.Reply writer(FakeAi.Request r) {
        String prompt = userText(r);
        Matcher count = Pattern.compile("Write (\\d+) question").matcher(prompt);
        int n = count.find() ? Integer.parseInt(count.group(1)) : 1;
        Matcher difficulty = Pattern.compile("Difficulty: all (SIMPLE|MEDIUM|HARD)").matcher(prompt);
        String level = difficulty.find() ? difficulty.group(1) : "SIMPLE";
        Matcher ev = EVIDENCE.matcher(prompt);
        String fact = ev.find() ? ev.group(2) : "Cells are alive.";
        List<String> questions = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            int k = written.incrementAndGet();
            questions.add("""
                    {"question": "Question %d: which statement does the book make? %s",
                     "options": ["Nothing at all %d", "%s", "The opposite %d", "Something else %d"], "correct": "B",
                     "explanation": "The book says so.", "difficulty": "%s", "evidence": ["E1"]}"""
                    .formatted(k, fact.replace("\"", ""), k, fact.replace("\"", ""), k, k, level));
        }
        return new FakeAi.Reply(200, JsonMapper.shared().writeValueAsString(Map.of(
                "candidates", List.of(Map.of("content", Map.of("parts", List.of(Map.of("text",
                        "{\"questions\": [" + String.join(",", questions) + "]}"))))),
                "usageMetadata", Map.of("promptTokenCount", 1500, "candidatesTokenCount", 600))));
    }

    /**
     * Agrees (B), quoting the first evidence sentence exactly. For a picture question it picks the option the evidence
     * says, and quotes it.
     */
    private static FakeAi.Reply checker(FakeAi.Request r) {
        String text = userText(r);
        Matcher ev = EVIDENCE.matcher(text);
        String quote = ev.find() ? ev.group(2) : "";
        String answer = "B";
        if (text.contains("Look at Figure")) {
            Matcher label = Pattern.compile("Look at Figure (\\S+) from").matcher(text);
            label.find();
            String evidence = text.substring(text.indexOf("Evidence:")).replaceAll("\\s+", " ");
            int at = evidence.toLowerCase(java.util.Locale.ROOT).indexOf("figure " + label.group(1) + " ");
            evidence = at < 0 ? "" : evidence.substring(at, Math.min(evidence.length(), at + 120));
            Matcher option = Pattern.compile("(?m)^([A-D])\\. (.+)$").matcher(text.substring(0, text.indexOf("Evidence:")));
            while (option.find()) {
                if (evidence.contains(option.group(2).strip())) {
                    answer = option.group(1);
                    quote = option.group(2).strip();
                }
            }
        }
        return new FakeAi.Reply(200, JsonMapper.shared().writeValueAsString(Map.of(
                "choices", List.of(Map.of("message", Map.of("content", JsonMapper.shared().writeValueAsString(Map.of(
                        "answer", answer, "supported", true, "quote", quote, "confidence", "HIGH", "issues", List.of()))))),
                "usage", Map.of("prompt_tokens", 700, "completion_tokens", 120))));
    }

    private void checker() throws Exception {
        task("VALIDATION", model("{\"provider\": \"OPENAI\", \"model\": \"gpt-test\", \"displayName\": \"GPT checker\","
                + " \"forText\": true, \"free\": true}"));
    }

    private ResultActions send(String path, String body) throws Exception {
        return mvc.perform(post(path).header("Authorization", admin).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private String model(String body) throws Exception {
        return JsonPath.read(send("/api/admin/ai/models", body).andReturn().getResponse().getContentAsString(), "$.id");
    }

    private void task(String task, String modelId) throws Exception {
        mvc.perform(put("/api/admin/ai/settings/tasks/" + task).header("Authorization", admin)
                        .header("If-Match", "0").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"modelId\": \"" + modelId + "\"}"))
                .andExpect(status().isOk());
    }

    private static String userText(FakeAi.Request r) {
        StringBuilder b = new StringBuilder();
        r.body().path("messages").forEach(m -> b.append(m.path("content").asString("")).append('\n'));
        r.body().path("contents").forEach(c -> c.path("parts").forEach(p -> b.append(p.path("text").asString("")).append('\n')));
        return b.toString();
    }
}
