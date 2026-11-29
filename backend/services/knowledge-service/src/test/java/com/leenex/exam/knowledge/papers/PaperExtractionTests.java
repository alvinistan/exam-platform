package com.leenex.exam.knowledge.papers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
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
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.ResultActions;

/** A past paper and its mark scheme become reviewed rows of the question import template (AI extension Phase 6). */
class PaperExtractionTests extends KnowledgeTestSupport {

    private final String admin = "Bearer " + TestTokens.admin(UUID.randomUUID());
    private String curriculumId;

    @Autowired
    JobStore jobs;

    @Autowired
    JobRunner runner;

    @BeforeEach
    void clean() throws Exception {
        resetAi();
        jdbc.update("DELETE FROM paper_extraction");
        jdbc.update("DELETE FROM knowledge_node");
        jdbc.update("DELETE FROM job");
        jdbc.update("DELETE FROM material_version");
        jdbc.update("DELETE FROM material");
        jdbc.update("DELETE FROM curriculum");
        String body = mvc.perform(post("/api/admin/ai/curricula").header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"board\": \"Department of Examinations\", \"level\": \"G.C.E. O/L\", \"subject\": \"Science\"}"))
                .andReturn().getResponse().getContentAsString();
        curriculumId = JsonPath.read(body, "$.id");
    }

    private void runJobs() {
        while (JobsForTests.runQueued(jobs, runner) > 0) {
            // reading, indexing, graph, extraction
        }
    }

    private String upload(String title, String type, List<List<String>> pages, List<TestFiles.Mark> marks) throws Exception {
        String details = """
                {"curriculumId": "%s", "title": "%s", "type": "%s", "source": "Department of Examinations", "licence": "Permission"}"""
                .formatted(curriculumId, title, type);
        String body = mvc.perform(multipart("/api/admin/ai/materials")
                        .file(new MockMultipartFile("details", "", MediaType.APPLICATION_JSON_VALUE,
                                details.getBytes(StandardCharsets.UTF_8)))
                        .file(new MockMultipartFile("file", title + ".pdf", "application/octet-stream", TestFiles.pdf(pages, marks)))
                        .header("Authorization", admin))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        runJobs();
        return JsonPath.read(body, "$.id");
    }

    private static final List<List<String>> PAPER = List.of(
            List.of("Science Paper I. Answer all questions.",
                    "1. Which gas is released by photosynthesis in the chloroplast?",
                    "(1) carbon dioxide (2) oxygen (3) nitrogen (4) methane",
                    "2. Which structure controls what enters the cell?",
                    "(1) cell wall", "(2) cell membrane", "(3) nucleus", "(4) vacuole"),
            List.of("3. The diagram shows a circuit. What is the current?",
                    "(1) 1 A (2) 2 A (3) 3 A (4) 4 A",
                    "5. Which of these is a metal?",
                    "(1) sulphur (2) carbon (3) copper (4) iodine"));

    private static final List<List<String>> SCHEME = List.of(List.of("Science Paper I Marking Scheme",
            "1. (2) 2. (2) 3. (3) 5. (3)"));

    private String paper() throws Exception {
        return upload("OL 2024 Science Paper I", "PAST_PAPER", PAPER, List.of());
    }

    private String scheme() throws Exception {
        return upload("OL 2024 Science Marking Scheme", "MARK_SCHEME", SCHEME, List.of());
    }

    private void textbook() throws Exception {
        String id = upload("Science Grade 10", "TEXTBOOK", List.of(
                List.of("Photosynthesis happens in the chloroplast. Oxygen gas is released during photosynthesis."),
                List.of("The cell membrane controls what enters and leaves the cell.")),
                List.of(new TestFiles.Mark(1, "Chapter 8 Photosynthesis", 1),
                        new TestFiles.Mark(1, "Chapter 2 Structure and functions of the cell", 2)));
        mvc.perform(post("/api/admin/ai/materials/{id}/sections/approve-proposed", id).header("Authorization", admin));
        mvc.perform(post("/api/admin/ai/materials/{id}/approve", id).header("Authorization", admin)).andExpect(status().isOk());
        runJobs();
    }

    private ResultActions start(String paper, String scheme, String method) throws Exception {
        return mvc.perform(post("/api/admin/ai/papers").header("Authorization", admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"paperMaterialId\": \"" + paper + "\", \"markSchemeMaterialId\": "
                        + (scheme == null ? "null" : "\"" + scheme + "\"") + ", \"method\": \"" + method + "\"}"));
    }

    private String extraction(String paper, String scheme, String method) throws Exception {
        String id = JsonPath.read(start(paper, scheme, method).andExpect(status().isAccepted())
                .andExpect(jsonPath("$.extraction.status").value("QUEUED"))
                .andReturn().getResponse().getContentAsString(), "$.extraction.id");
        runJobs();
        return id;
    }

    @Test
    void questionsAnswersAndTopicsAreFoundAndOnlyApprovedOnesAreExported() throws Exception {
        textbook();
        String id = extraction(paper(), scheme(), "RULES");
        mvc.perform(get("/api/admin/ai/papers/{id}", id).header("Authorization", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.extraction.status").value("COMPLETED"))
                .andExpect(jsonPath("$.extraction.subject").value("Science"))
                .andExpect(jsonPath("$.extraction.module").value("Topics"))
                .andExpect(jsonPath("$.extraction.counts.total").value(4))
                .andExpect(jsonPath("$.extraction.counts.withAnswer").value(4))
                .andExpect(jsonPath("$.extraction.warnings[0]").value("Not found: question 4. Add them by hand if needed."))
                .andExpect(jsonPath("$.questions[0].question.options[1]").value("oxygen"))
                .andExpect(jsonPath("$.questions[0].question.correct").value("B"))
                .andExpect(jsonPath("$.questions[0].question.answerSource").value("MARK_SCHEME"))
                .andExpect(jsonPath("$.questions[0].question.topic").value("Photosynthesis"))
                .andExpect(jsonPath("$.questions[1].question.topic").value("Structure and functions of the cell"))
                .andExpect(jsonPath("$.questions[0].problems", hasSize(0)))
                .andExpect(jsonPath("$.questions[2].question.needsFigure").value(true))
                // nothing in the textbook is about circuits or metals: the admin chooses those topics
                .andExpect(jsonPath("$.questions[2].problems", hasItem("Choose the topic.")))
                .andExpect(jsonPath("$.questions[3].problems", hasItem("Choose the topic.")));

        mvc.perform(get("/api/admin/ai/papers/{id}/export", id).header("Authorization", admin)).andExpect(status().isConflict());
        mvc.perform(post("/api/admin/ai/papers/{id}/approve-ready", id).header("Authorization", admin))
                .andExpect(jsonPath("$.approved").value(2));

        String csv = mvc.perform(get("/api/admin/ai/papers/{id}/export", id).param("format", "csv").header("Authorization", admin))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
                        .string("Content-Disposition", containsString("ol-2024-science-paper-i-questions.csv")))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        String[] lines = csv.replace("﻿", "").split("\r\n");
        assertThat(lines[0]).isEqualTo(String.join(",", ImportRules.COLUMNS));
        assertThat(lines).hasSize(3);
        assertThat(lines[1]).isEqualTo("Science,Topics,Photosynthesis,SINGLE,"
                + "Which gas is released by photosynthesis in the chloroplast?,carbon dioxide,oxygen,nitrogen,methane,,B,"
                + "\"Source: OL 2024 Science Paper I, question 1.\",,,MEDIUM,90,past paper|ol 2024 science paper i|q1,1");

        byte[] xlsx = mvc.perform(get("/api/admin/ai/papers/{id}/export", id).header("Authorization", admin))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(xlsx))) {
            assertThat(wb.getSheet("Questions").getRow(0).getCell(10).getStringCellValue()).isEqualTo("correct");
            assertThat(wb.getSheet("Questions").getLastRowNum()).isEqualTo(2);
        }
    }

    @Test
    void anAdminFixesAQuestionAndCantApproveItUntilItIsReady() throws Exception {
        String id = extraction(paper(), null, "RULES");
        String body = mvc.perform(get("/api/admin/ai/papers/{id}", id).header("Authorization", admin))
                .andExpect(jsonPath("$.extraction.warnings", hasItem("No mark scheme was chosen. Enter the correct answers by hand.")))
                .andReturn().getResponse().getContentAsString();
        String q = JsonPath.read(body, "$.questions[3].question.id");
        String edit = """
                {"question": "Which of these is a metal?", "options": ["sulphur", "carbon", "copper", "iodine"],
                 "type": "SINGLE", "correct": %s, "needsFigure": false, "topic": %s, "difficulty": "SIMPLE",
                 "seconds": 60, "status": "APPROVED"}""";
        mvc.perform(put("/api/admin/ai/papers/{id}/questions/{q}", id, q).header("Authorization", admin).header("If-Match", "0")
                        .contentType(MediaType.APPLICATION_JSON).content(edit.formatted("null", "null")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.blockers", hasItem("Choose the correct answer.")))
                .andExpect(jsonPath("$.blockers", hasItem("Choose the topic.")));
        mvc.perform(put("/api/admin/ai/papers/{id}/questions/{q}", id, q).header("Authorization", admin).header("If-Match", "0")
                        .contentType(MediaType.APPLICATION_JSON).content(edit.formatted("\"c\"", "\"Structure of matter\"")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.questions[3].question.status").value("APPROVED"))
                .andExpect(jsonPath("$.questions[3].question.correct").value("C"))
                .andExpect(jsonPath("$.questions[3].question.answerSource").value("ADMIN"));
        mvc.perform(put("/api/admin/ai/papers/{id}/questions/{q}", id, q).header("Authorization", admin).header("If-Match", "0")
                        .contentType(MediaType.APPLICATION_JSON).content(edit.formatted("\"C\"", "\"Structure of matter\"")))
                .andExpect(status().isConflict());

        mvc.perform(post("/api/admin/ai/papers/{id}/questions", id).header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"number\": 4, \"page\": 2, \"question\": "
                                + edit.formatted("\"A\"", "\"Electricity\"").replace("SIMPLE", "MEDIUM") + "}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.questions[3].question.number").value(4))
                .andExpect(jsonPath("$.questions[3].question.foundBy").value("ADMIN"));
    }

    @Test
    void onlyAReadPastPaperAndAMarkSchemeOfTheSameCurriculumCanBeUsed() throws Exception {
        String scheme = scheme();
        start(scheme, null, "RULES").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].message").value("Choose a past paper or model paper."));
        String paper = paper();
        start(paper, paper, "RULES").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].message").value("Choose a mark scheme."));
        start(paper, scheme, "AI").andExpect(status().isConflict());
    }

    @Test
    void aiReadsOnlyThePagesTheRulesMissedAndWhatItSaysMustBeInThePaper() throws Exception {
        String model = JsonPath.read(mvc.perform(post("/api/admin/ai/models").header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"provider": "GEMINI", "model": "gemini-test", "displayName": "Gemini free",
                                 "forText": true, "free": true}"""))
                .andReturn().getResponse().getContentAsString(), "$.id");
        mvc.perform(put("/api/admin/ai/settings/tasks/EXTRACTION").header("Authorization", admin).header("If-Match", "0")
                .contentType(MediaType.APPLICATION_JSON).content("{\"modelId\": \"" + model + "\"}")).andExpect(status().isOk());
        // question 4 is printed in a layout the rules don't read
        String paper = upload("OL 2024 Science Paper I", "PAST_PAPER", List.of(PAPER.get(0), List.of(
                "3. The diagram shows a circuit. What is the current?", "(1) 1 A (2) 2 A (3) 3 A (4) 4 A",
                "Question four: Which planet is largest?", "i. Mars ii. Jupiter iii. Venus iv. Earth",
                "5. Which of these is a metal?", "(1) sulphur (2) carbon (3) copper (4) iodine")), List.of());
        FakeAi.answer("/gemini/models/gemini-test:generateContent", r -> new FakeAi.Reply(200, """
                {"candidates": [{"content": {"parts": [{"text": "{\\"questions\\": [{\\"number\\": 4, \\"question\\": \\"Which planet is largest?\\", \\"options\\": [\\"Mars\\", \\"Jupiter\\", \\"Venus\\", \\"Earth\\"]}, {\\"number\\": 6, \\"question\\": \\"Invented question?\\", \\"options\\": [\\"a\\", \\"b\\", \\"c\\", \\"d\\"]}]}"}]}}],
                 "usageMetadata": {"promptTokenCount": 300, "candidatesTokenCount": 80}}"""));
        String id = extraction(paper, null, "AI");
        assertThat(FakeAi.requests()).hasSize(1);
        assertThat(FakeAi.requests().getFirst().body().path("contents").path(0).path("parts").path(0).path("text").asString())
                .startsWith("<page number=\"2\">");
        mvc.perform(get("/api/admin/ai/papers/{id}", id).header("Authorization", admin))
                .andExpect(jsonPath("$.extraction.counts.total").value(5))
                .andExpect(jsonPath("$.questions[3].question.foundBy").value("AI"))
                .andExpect(jsonPath("$.questions[3].question.options[1]").value("Jupiter"))
                .andExpect(jsonPath("$.questions[3].question.correct").doesNotExist())
                .andExpect(jsonPath("$.extraction.warnings", hasItem(
                        "AI read 1 question the rules missed; 1 AI answer was left out because the words weren't in the paper.")));
    }

    @Test
    void withoutABudgetTheAiIsSkippedAndTheRuleResultsAreKept() throws Exception {
        String model = JsonPath.read(mvc.perform(post("/api/admin/ai/models").header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"provider": "OPENAI", "model": "gpt-test", "displayName": "GPT", "forText": true,
                                 "inputPricePerMtok": 1, "outputPricePerMtok": 4}"""))
                .andReturn().getResponse().getContentAsString(), "$.id");
        mvc.perform(put("/api/admin/ai/settings/tasks/EXTRACTION").header("Authorization", admin).header("If-Match", "0")
                .contentType(MediaType.APPLICATION_JSON).content("{\"modelId\": \"" + model + "\"}")).andExpect(status().isOk());
        String id = extraction(paper(), null, "AI");
        mvc.perform(get("/api/admin/ai/papers/{id}", id).header("Authorization", admin))
                .andExpect(jsonPath("$.extraction.status").value("COMPLETED"))
                .andExpect(jsonPath("$.extraction.counts.total").value(4))
                .andExpect(jsonPath("$.extraction.warnings", hasItem(containsString("AI wasn't used: Paid AI calls are blocked"))));
        assertThat(FakeAi.requests()).isEmpty();
    }
}
