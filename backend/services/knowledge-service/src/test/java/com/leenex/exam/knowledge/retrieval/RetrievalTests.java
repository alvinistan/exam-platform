package com.leenex.exam.knowledge.retrieval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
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
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.ResultActions;

/** Approved materials become searchable: chunks, embeddings, hybrid search with evidence (AI extension Phase 5). */
class RetrievalTests extends KnowledgeTestSupport {

    private final String admin = "Bearer " + TestTokens.admin(UUID.randomUUID());
    private String curriculumId;

    @Autowired
    JobStore jobs;

    @Autowired
    JobRunner runner;

    @BeforeEach
    void clean() throws Exception {
        resetAi();
        cleanLibrary();
        String body = mvc.perform(post("/api/admin/ai/curricula").header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"board\": \"Cambridge International\", \"level\": \"IGCSE\", \"subject\": \"Biology\"}"))
                .andReturn().getResponse().getContentAsString();
        curriculumId = JsonPath.read(body, "$.id");
    }

    private void runJobs() {
        while (JobsForTests.runQueued(jobs, runner) > 0) {
            // indexing queues embedding, so run until nothing is left
        }
    }

    /** Uploads a 3-page book with two chapters, reads it, approves every section and the material. */
    private String approvedBook(String title, List<List<String>> pages) throws Exception {
        String details = """
                {"curriculumId": "%s", "title": "%s", "type": "TEXTBOOK", "source": "Publisher", "licence": "School licence"}"""
                .formatted(curriculumId, title);
        String body = mvc.perform(multipart("/api/admin/ai/materials")
                        .file(new MockMultipartFile("details", "", MediaType.APPLICATION_JSON_VALUE,
                                details.getBytes(StandardCharsets.UTF_8)))
                        .file(new MockMultipartFile("file", title + ".pdf", "application/octet-stream",
                                TestFiles.pdf(pages, List.of(new TestFiles.Mark(1, "Chapter 1 Cells", 1),
                                        new TestFiles.Mark(1, "Chapter 2 Plants", 3)))))
                        .header("Authorization", admin))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(body, "$.id");
        runJobs();
        mvc.perform(post("/api/admin/ai/materials/{id}/sections/approve-proposed", id).header("Authorization", admin))
                .andExpect(status().isOk());
        mvc.perform(post("/api/admin/ai/materials/{id}/approve", id).header("Authorization", admin))
                .andExpect(status().isOk());
        return id;
    }

    private static final List<List<String>> BIOLOGY = List.of(
            List.of("The cell membrane controls what enters and leaves the cell.",
                    "Mitochondria release energy by aerobic respiration."),
            List.of("Ribosomes make proteins from amino acids inside every cell."),
            List.of("Photosynthesis in the chloroplast uses light energy, carbon dioxide and water to make glucose."));

    private ResultActions search(String query) throws Exception {
        return mvc.perform(post("/api/admin/ai/retrieval/search").header("Authorization", admin)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"query\": \"" + query + "\", \"curriculumId\": \"" + curriculumId + "\"}"));
    }

    private String freeEmbeddingModel() throws Exception {
        String body = mvc.perform(post("/api/admin/ai/models").header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"provider": "GEMINI", "model": "gemini-embedding-test", "displayName": "Gemini embedding",
                                 "forEmbedding": true, "free": true, "enabled": true}"""))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(body, "$.id");
        mvc.perform(put("/api/admin/ai/settings/tasks/EMBEDDING").header("Authorization", admin).header("If-Match", "0")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"modelId\": \"" + id + "\"}"))
                .andExpect(status().isOk());
        return id;
    }

    @Test
    void approvingIndexesTheBookAndKeywordSearchShowsTheEvidence() throws Exception {
        String id = approvedBook("Biology Coursebook", BIOLOGY);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM job WHERE type = 'INDEXING'", Integer.class)).isEqualTo(1);
        runJobs();

        mvc.perform(get("/api/admin/ai/materials/{id}/index", id).header("Authorization", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.chunks").value(2))
                .andExpect(jsonPath("$.embedded").value(0))
                .andExpect(jsonPath("$.canEmbed").value(false));

        search("photosynthesis glucose")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.mode").value("KEYWORD_ONLY"))
                .andExpect(jsonPath("$.notice", containsString("no embedding model")))
                .andExpect(jsonPath("$.hits", hasSize(1)))
                .andExpect(jsonPath("$.hits[0].materialTitle").value("Biology Coursebook"))
                .andExpect(jsonPath("$.hits[0].sectionTitle").value("Chapter 2 Plants"))
                .andExpect(jsonPath("$.hits[0].pageFrom").value(3))
                .andExpect(jsonPath("$.hits[0].keywordRank").value(1))
                .andExpect(jsonPath("$.hits[0].text", containsString("chloroplast")));
        assertThat(FakeAi.requests()).isEmpty();
    }

    @Test
    void withAFreeEmbeddingModelChunksAreEmbeddedAndSearchIsHybrid() throws Exception {
        freeEmbeddingModel();
        String id = approvedBook("Biology Coursebook", BIOLOGY);
        runJobs();
        mvc.perform(get("/api/admin/ai/materials/{id}/index", id).header("Authorization", admin))
                .andExpect(jsonPath("$.embedded").value(2))
                .andExpect(jsonPath("$.embeddingModel").value("Gemini embedding"));
        String body = search("How do ribosomes make proteins?")
                .andExpect(jsonPath("$.mode").value("HYBRID"))
                .andExpect(jsonPath("$.notice").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        List<Integer> meaning = JsonPath.read(body, "$.hits[?(@.sectionTitle == 'Chapter 1 Cells')].meaningRank");
        assertThat(meaning).containsExactly(1);
        // 1 batch for the book's chunks, 1 for the question
        assertThat(FakeAi.requests()).hasSize(2);
        assertThat(FakeAi.requests().getFirst().body().path("requests").path(0).path("content").path("parts").path(0)
                .path("text").asString()).startsWith("Biology Coursebook — Chapter 1 Cells\n\n");

        // indexing again keeps the embeddings of unchanged chunks: no new calls
        mvc.perform(post("/api/admin/ai/materials/{id}/index", id).header("Authorization", admin))
                .andExpect(status().isAccepted());
        runJobs();
        assertThat(FakeAi.requests()).hasSize(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM chunk WHERE embedding IS NOT NULL", Integer.class)).isEqualTo(2);
    }

    @Test
    void theSameTextIsEmbeddedOnceAndTheCacheRecordsWhatItSaved() throws Exception {
        String body = mvc.perform(post("/api/admin/ai/models").header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"provider": "GEMINI", "model": "gemini-embedding-test", "displayName": "Gemini embedding",
                                 "forEmbedding": true, "inputPricePerMtok": 20, "enabled": true}"""))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String model = JsonPath.read(body, "$.id");
        mvc.perform(put("/api/admin/ai/settings/tasks/EMBEDDING").header("Authorization", admin).header("If-Match", "0")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"modelId\": \"" + model + "\"}"))
                .andExpect(status().isOk());
        for (String scope : List.of("MONTH", "DAY", "JOB")) {
            mvc.perform(put("/api/admin/ai/budgets/{s}", scope).header("Authorization", admin).header("If-Match", "0")
                    .contentType(MediaType.APPLICATION_JSON).content("{\"limitUsd\": 50}")).andExpect(status().isOk());
        }
        String first = approvedBook("Biology Coursebook", BIOLOGY);
        runJobs();
        search("How do ribosomes make proteins?").andExpect(jsonPath("$.mode").value("HYBRID"));
        search("How do ribosomes make proteins?").andExpect(jsonPath("$.mode").value("HYBRID"));
        // 1 batch for the book, 1 for the question; the second search came from the cache
        assertThat(FakeAi.requests()).hasSize(2);

        // A new edition whose first chapter is unchanged: only the changed chapter is sent.
        approvedBook("Biology Coursebook", List.of(BIOLOGY.get(0), BIOLOGY.get(1),
                List.of("Photosynthesis makes glucose and releases oxygen in the chloroplast.")));
        runJobs();
        assertThat(FakeAi.requests()).hasSize(3);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM chunk WHERE embedding IS NOT NULL", Integer.class)).isEqualTo(4);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ai_usage WHERE status = 'CACHED'", Integer.class)).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT sum(saved_usd) > 0 FROM ai_usage WHERE status = 'CACHED'", Boolean.class)).isTrue();
        assertThat(jdbc.queryForObject("SELECT sum(cost_usd) FROM ai_usage WHERE status = 'CACHED'", java.math.BigDecimal.class))
                .isZero();

        mvc.perform(get("/api/admin/ai/overview").header("Authorization", admin)).andExpect(status().isOk())
                .andExpect(jsonPath("$.monthCachedCalls").value(2))
                .andExpect(jsonPath("$.cachedEmbeddings").value(4))
                .andExpect(jsonPath("$.byTask[0].key").value("EMBEDDING"))
                .andExpect(jsonPath("$.byTask[0].calls").value(3))
                .andExpect(jsonPath("$.byTask[0].cached").value(2))
                .andExpect(jsonPath("$.days.length()").value(30));
        assertThat(first).isNotBlank();
    }

    @Test
    void onlyApprovedMaterialIsSearched() throws Exception {
        String id = approvedBook("Biology Coursebook", BIOLOGY);
        runJobs();
        search("mitochondria").andExpect(jsonPath("$.hits", hasSize(1)));
        mvc.perform(post("/api/admin/ai/materials/{id}/reject", id).header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"note\": \"Wrong edition\"}"))
                .andExpect(status().isOk());
        search("mitochondria").andExpect(jsonPath("$.hits", hasSize(0)));
        mvc.perform(post("/api/admin/ai/materials/{id}/index", id).header("Authorization", admin))
                .andExpect(status().isConflict());
    }

    @Test
    void aPaidEmbeddingModelWithNoBudgetStopsTheJobWithTheReasonAndSearchFallsBack() throws Exception {
        String body = mvc.perform(post("/api/admin/ai/models").header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"provider": "OPENAI", "model": "text-embedding-3-small", "displayName": "OpenAI small",
                                 "forEmbedding": true, "free": false, "inputPricePerMtok": 0.02, "enabled": true}"""))
                .andReturn().getResponse().getContentAsString();
        mvc.perform(put("/api/admin/ai/settings/tasks/EMBEDDING").header("Authorization", admin).header("If-Match", "0")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"modelId\": \"" + JsonPath.read(body, "$.id") + "\"}"))
                .andExpect(status().isOk());
        String id = approvedBook("Biology Coursebook", BIOLOGY);
        runJobs();
        assertThat(jdbc.queryForObject("SELECT status || ' ' || last_error FROM job WHERE type = 'EMBEDDING'", String.class))
                .startsWith("FAILED Paid AI calls are blocked").endsWith("0 of 2 pieces were done.");
        assertThat(FakeAi.requests()).isEmpty();
        search("photosynthesis")
                .andExpect(jsonPath("$.mode").value("KEYWORD_ONLY"))
                .andExpect(jsonPath("$.notice", containsString("monthly budget is $0")))
                .andExpect(jsonPath("$.hits", hasSize(1)));
        mvc.perform(post("/api/admin/ai/materials/{id}/embed", id).header("Authorization", admin))
                .andExpect(status().isAccepted());
    }
}
