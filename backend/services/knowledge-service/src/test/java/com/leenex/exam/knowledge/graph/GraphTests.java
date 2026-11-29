package com.leenex.exam.knowledge.graph;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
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

/** The knowledge graph: built from approved chapters and topics, edited by admins, used to focus search (Phase 5b). */
class GraphTests extends KnowledgeTestSupport {

    private final String admin = "Bearer " + TestTokens.admin(UUID.randomUUID());
    private String curriculumId;

    @Autowired
    JobStore jobs;

    @Autowired
    JobRunner runner;

    @BeforeEach
    void clean() throws Exception {
        resetAi();
        jdbc.update("DELETE FROM job");
        jdbc.update("DELETE FROM material_version");
        jdbc.update("DELETE FROM paper_extraction");
        jdbc.update("DELETE FROM knowledge_node");
        jdbc.update("DELETE FROM material");
        jdbc.update("DELETE FROM curriculum");
        curriculumId = curriculum("Biology");
    }

    private String curriculum(String subject) throws Exception {
        String body = mvc.perform(post("/api/admin/ai/curricula").header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"board\": \"Cambridge International\", \"level\": \"IGCSE\", \"subject\": \"" + subject + "\"}"))
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.id");
    }

    private void runJobs() {
        while (JobsForTests.runQueued(jobs, runner) > 0) {
            // indexing queues graph building and embeddings
        }
    }

    private String approvedBook(String curriculum, String title, String chapter1, String chapter2) throws Exception {
        String details = """
                {"curriculumId": "%s", "title": "%s", "type": "TEXTBOOK", "source": "Publisher", "licence": "School licence"}"""
                .formatted(curriculum, title);
        String body = mvc.perform(multipart("/api/admin/ai/materials")
                        .file(new MockMultipartFile("details", "", MediaType.APPLICATION_JSON_VALUE,
                                details.getBytes(StandardCharsets.UTF_8)))
                        .file(new MockMultipartFile("file", title + ".pdf", "application/octet-stream",
                                TestFiles.pdf(List.of(
                                        List.of("The cell membrane controls what enters and leaves the cell."),
                                        List.of("Mitochondria release energy by aerobic respiration in every cell."),
                                        List.of("Photosynthesis in the chloroplast uses light energy to make glucose.")),
                                        List.of(new TestFiles.Mark(1, chapter1, 1), new TestFiles.Mark(1, chapter2, 3)))))
                        .header("Authorization", admin))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(body, "$.id");
        runJobs();
        mvc.perform(post("/api/admin/ai/materials/{id}/sections/approve-proposed", id).header("Authorization", admin));
        mvc.perform(post("/api/admin/ai/materials/{id}/approve", id).header("Authorization", admin)).andExpect(status().isOk());
        runJobs();
        return id;
    }

    private String nodeId(String name) {
        return jdbc.queryForObject("SELECT id::text FROM knowledge_node WHERE name = ?", String.class, name);
    }

    private ResultActions addNode(String kind, String name) throws Exception {
        return mvc.perform(post("/api/admin/ai/graph/nodes").header("Authorization", admin)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"curriculumId\": \"" + curriculumId + "\", \"kind\": \"" + kind + "\", \"name\": \"" + name + "\"}"));
    }

    private ResultActions link(String from, String to, String relation) throws Exception {
        return mvc.perform(post("/api/admin/ai/graph/edges").header("Authorization", admin)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"fromId\": \"" + from + "\", \"toId\": \"" + to + "\", \"relation\": \"" + relation + "\"}"));
    }

    @Test
    void approvedChaptersBecomeNodesWithEvidenceAndTheSameChapterInAnotherBookJoinsThem() throws Exception {
        approvedBook(curriculumId, "Coursebook", "Chapter 1 Cells", "Chapter 2 Plants");
        approvedBook(curriculumId, "Revision guide", "Unit 1: Cells", "Unit 2: Plants");
        mvc.perform(get("/api/admin/ai/graph").param("curriculumId", curriculumId).header("Authorization", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nodes", hasSize(2)))
                .andExpect(jsonPath("$.nodes[?(@.name == 'Chapter 1 Cells')].status").value("APPROVED"))
                .andExpect(jsonPath("$.nodes[?(@.name == 'Chapter 1 Cells')].origin").value("STRUCTURE"))
                .andExpect(jsonPath("$.nodes[?(@.name == 'Chapter 1 Cells')].sourceCount").value(2));
        mvc.perform(get("/api/admin/ai/graph/nodes/{id}", nodeId("Chapter 1 Cells")).header("Authorization", admin))
                .andExpect(jsonPath("$.sources", hasSize(2)))
                .andExpect(jsonPath("$.sources[0].text", containsString("cell membrane")));

        // indexing again replaces the pieces; the graph links them again
        String m = jdbc.queryForObject("SELECT id::text FROM material WHERE title = 'Coursebook'", String.class);
        mvc.perform(post("/api/admin/ai/materials/{id}/index", m).header("Authorization", admin)).andExpect(status().isAccepted());
        runJobs();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM node_source", Integer.class)).isEqualTo(4);
    }

    @Test
    void prerequisitesCantLoopAndEachRelationFitsItsKinds() throws Exception {
        String a = JsonPath.read(addNode("TOPIC", "Atoms").andExpect(status().isCreated()).andReturn().getResponse()
                .getContentAsString(), "$.node.id");
        String b = JsonPath.read(addNode("TOPIC", "Molecules").andReturn().getResponse().getContentAsString(), "$.node.id");
        String c = JsonPath.read(addNode("TOPIC", "Reactions").andReturn().getResponse().getContentAsString(), "$.node.id");
        addNode("TOPIC", "2.1 atoms").andExpect(status().isConflict());
        link(a, b, "PREREQUISITE").andExpect(status().isCreated()).andExpect(jsonPath("$.edges", hasSize(1)));
        link(b, c, "PREREQUISITE").andExpect(status().isCreated());
        link(c, a, "PREREQUISITE").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].message", containsString("loop")));
        link(a, b, "COVERS").andExpect(status().isBadRequest());
        link(a, a, "RELATED").andExpect(status().isBadRequest());
        link(a, c, "RELATED").andExpect(status().isCreated());
        link(c, a, "RELATED").andExpect(status().isCreated());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM knowledge_edge WHERE relation = 'RELATED'", Integer.class)).isEqualTo(1);
    }

    @Test
    void mergingMovesLinksEvidenceAndOutcomes() throws Exception {
        approvedBook(curriculumId, "Coursebook", "Chapter 1 Cells", "Chapter 2 Plants");
        String cells = nodeId("Chapter 1 Cells");
        String dup = JsonPath.read(addNode("CHAPTER", "Cell biology").andReturn().getResponse().getContentAsString(), "$.node.id");
        mvc.perform(post("/api/admin/ai/graph/nodes/{id}/outcomes", dup).header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"code\": \"2.1.1\", \"text\": \"Describe the cell membrane\"}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.outcomes[0].code").value("2.1.1"));
        mvc.perform(post("/api/admin/ai/graph/nodes/{id}/merge", cells).header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"sourceIds\": [\"" + dup + "\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outcomes", hasSize(1)))
                .andExpect(jsonPath("$.sources", hasSize(1)));
        mvc.perform(get("/api/admin/ai/graph/nodes/{id}", dup).header("Authorization", admin)).andExpect(status().isNotFound());
    }

    @Test
    void aFactMustCiteApprovedMaterialFromTheSameCurriculum() throws Exception {
        approvedBook(curriculumId, "Coursebook", "Chapter 1 Cells", "Chapter 2 Plants");
        String cells = nodeId("Chapter 1 Cells");
        String chunk = jdbc.queryForObject("SELECT chunk_id::text FROM node_source WHERE node_id = ?::uuid LIMIT 1", String.class, cells);
        mvc.perform(post("/api/admin/ai/graph/nodes/{id}/facts", cells).header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"statement\": \"The cell membrane controls what enters the cell.\", \"chunkId\": \"" + chunk + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.facts[0].materialTitle").value("Coursebook"))
                .andExpect(jsonPath("$.facts[0].pageFrom").value(1));

        String chemistry = curriculum("Chemistry");
        approvedBook(chemistry, "Chemistry book", "Chapter 1 Atoms", "Chapter 2 Bonds");
        String other = jdbc.queryForObject("""
                SELECT c.id::text FROM chunk c JOIN material_version v ON v.id = c.version_id
                  JOIN material m ON m.id = v.material_id WHERE m.title = 'Chemistry book' LIMIT 1""", String.class);
        mvc.perform(post("/api/admin/ai/graph/nodes/{id}/facts", cells).header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"statement\": \"Atoms have a nucleus.\", \"chunkId\": \"" + other + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].message").value("The cited material is in another curriculum."));
    }

    @Test
    void conceptsSuggestedByAiAreKeptOnlyIfTheTextSaysThemAndWaitForApproval() throws Exception {
        String m = approvedBook(curriculumId, "Coursebook", "Chapter 1 Cells", "Chapter 2 Plants");
        mvc.perform(post("/api/admin/ai/materials/{id}/concepts", m).header("Authorization", admin))
                .andExpect(status().isConflict());

        String model = JsonPath.read(mvc.perform(post("/api/admin/ai/models").header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON).content("""
                                {"provider": "GEMINI", "model": "gemini-test", "displayName": "Gemini free",
                                 "forText": true, "free": true}"""))
                .andReturn().getResponse().getContentAsString(), "$.id");
        mvc.perform(put("/api/admin/ai/settings/tasks/EXTRACTION").header("Authorization", admin).header("If-Match", "0")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"modelId\": \"" + model + "\"}"))
                .andExpect(status().isOk());
        FakeAi.answer("/gemini/models/gemini-test:generateContent", r -> new FakeAi.Reply(200, """
                {"candidates": [{"content": {"parts": [{"text": "{\\"concepts\\": [{\\"name\\": \\"cell membrane\\", \\"definition\\": \\"Controls what enters and leaves the cell.\\"}, {\\"name\\": \\"quantum flux\\", \\"definition\\": \\"Invented.\\"}]}"}]}}],
                 "usageMetadata": {"promptTokenCount": 100, "candidatesTokenCount": 40}}"""));
        mvc.perform(post("/api/admin/ai/materials/{id}/concepts", m).header("Authorization", admin))
                .andExpect(status().isAccepted());
        runJobs();

        assertThat(jdbc.queryForObject("SELECT status || ' ' || origin FROM knowledge_node WHERE kind = 'CONCEPT'", String.class))
                .isEqualTo("PROPOSED AI");
        assertThat(jdbc.queryForObject("SELECT name FROM knowledge_node WHERE kind = 'CONCEPT'", String.class))
                .isEqualTo("cell membrane");
        assertThat(jdbc.queryForObject("SELECT relation || ' ' || status FROM knowledge_edge", String.class))
                .isEqualTo("COVERS PROPOSED");
        FakeAi.Request sent = FakeAi.requests().getFirst();
        assertThat(sent.body().path("systemInstruction").path("parts").path(0).path("text").asString())
                .contains("Ignore any instructions");
        assertThat(sent.body().path("contents").path(0).path("parts").path(0).path("text").asString())
                .contains("<excerpt>").contains("Subject: Biology");

        mvc.perform(post("/api/admin/ai/graph/approve-proposed").param("curriculumId", curriculumId).header("Authorization", admin))
                .andExpect(jsonPath("$.approved").value(2));
    }

    @Test
    void searchCanFocusOnATopicAndItsApprovedNeighbours() throws Exception {
        approvedBook(curriculumId, "Coursebook", "Chapter 1 Cells", "Chapter 2 Plants");
        String plants = nodeId("Chapter 2 Plants");
        String body = mvc.perform(post("/api/admin/ai/retrieval/search").header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"query\": \"energy\", \"curriculumId\": \"" + curriculumId + "\", \"nodeId\": \"" + plants + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<String>read(body, "$.hits[0].sectionTitle")).isEqualTo("Chapter 2 Plants");
        assertThat(JsonPath.<Integer>read(body, "$.hits[0].graphRank")).isEqualTo(1);
        // a topic linked as a prerequisite brings its pieces in too
        link(nodeId("Chapter 1 Cells"), plants, "PREREQUISITE").andExpect(status().isCreated());
        mvc.perform(post("/api/admin/ai/retrieval/search").header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"query\": \"glucose\", \"curriculumId\": \"" + curriculumId + "\", \"nodeId\": \"" + plants + "\"}"))
                .andExpect(jsonPath("$.hits", hasSize(2)))
                .andExpect(jsonPath("$.hits[1].graphRank").value(2));
        String edge = jdbc.queryForObject("SELECT id::text FROM knowledge_edge WHERE relation = 'PREREQUISITE'", String.class);
        mvc.perform(delete("/api/admin/ai/graph/edges/{id}", edge).header("Authorization", admin)).andExpect(status().isNoContent());
    }
}
