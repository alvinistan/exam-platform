package com.leenex.exam.knowledge.syllabus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.jayway.jsonpath.JsonPath;
import com.leenex.exam.knowledge.FakeAi;
import com.leenex.exam.knowledge.FakeCatalog;
import com.leenex.exam.knowledge.KnowledgeTestSupport;
import com.leenex.exam.knowledge.jobs.JobRunner;
import com.leenex.exam.knowledge.jobs.JobStore;
import com.leenex.exam.knowledge.jobs.JobsForTests;
import com.leenex.exam.platform.security.TestTokens;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Chapters, subtopics and their lessons from a syllabus (9 Dec 2026): the outline is read from the category's own
 * approved syllabus, checked against its pages, previewed beside the tree (matching items made by hand), added only
 * when the admin applies it, and its learning outcomes then ground the writing of every section.
 */
class SyllabusTreeTests extends KnowledgeTestSupport {

    static final String ADMIN = TestTokens.admin(UUID.randomUUID());
    static final JsonMapper JSON = JsonMapper.shared();
    static final String GENERATE = "/gemini/models/gemini-test:generateContent";
    static final UUID CATEGORY = UUID.randomUUID();
    static final UUID OTHER = UUID.randomUUID();
    static final UUID AS = UUID.randomUUID();
    static final UUID CELLS = UUID.randomUUID();
    static final UUID MICROSCOPE = UUID.randomUUID();

    static final String PAGES = """
            2 Subject content
            1 Cell structure
            1.1 The microscope in cell studies
            Candidates should be able to:
            1 make temporary preparations of cellular material suitable for viewing with a light micro-
            scope
            2 calculate magnification of drawings and images
            1.2 Cells as the basic units of living organisms
            Candidates should be able to:
            1 describe and interpret photomicrographs of cells
            2 Biological molecules
            2.1 Testing for biological molecules
            Candidates should be able to:
            1 carry out the Benedict's test for reducing sugars""";

    static final String OUTLINE = """
            {"chapters": [
              {"number": "1", "title": "Cell structure", "subtopics": [
                {"number": "1.1", "title": "1.1 The microscope in cell studies", "outcomes": [
                   "1 make temporary preparations of cellular material suitable for viewing with a light microscope",
                   "calculate magnification of drawings and images"]},
                {"number": "1.2", "title": "Cells as the basic units of living organisms",
                 "outcomes": ["describe and interpret photomicrographs of cells"]}]},
              {"number": "2", "title": "Biological molecules", "subtopics": [
                {"number": "2.1", "title": "Testing for biological molecules",
                 "outcomes": ["carry out the Benedict's test for reducing sugars"]},
                {"number": "2.9", "title": "Quantum enzymes", "outcomes": ["levitate"]}]}]}""";

    @Autowired
    JobStore jobs;
    @Autowired
    JobRunner runner;

    UUID syllabus;
    /** The subtopic content-service now knows as "1.1" (after the tree was applied). */
    final List<String> imported = new ArrayList<>();

    @BeforeEach
    void clean() throws Exception {
        resetAi();
        removeOwnRows();
        treePrompt();
        imported.clear();
        syllabus = syllabus(CATEGORY, "Cambridge Biology 9700 syllabus", "APPROVED");
        FakeCatalog.answerLessons(r -> {
            String path = r.path();
            if (path.endsWith("/tree")) {
                return new FakeCatalog.Reply(200, tree());
            }
            if (path.endsWith("/sections")) {
                return new FakeCatalog.Reply(200, """
                        {"sections": [{"key": "learn", "name": "Learn", "contentTypes": ["heading", "paragraph", "list"]},
                                      {"key": "memory-booster", "name": "Memory Booster",
                                       "contentTypes": ["heading", "paragraph", "list"]}]}""");
            }
            if (path.endsWith("/tree-import")) {
                r.json().path("nodes").forEach(n -> imported.add(n.path("externalId").asString()));
                return new FakeCatalog.Reply(200, "{\"created\": 2, \"retitled\": 0, \"unchanged\": 0, \"linked\": 2}");
            }
            return null;
        });
    }

    /** Other test classes clear the prompts; a run must not outlive its test and hold on to them. */
    @AfterEach
    void removeOwnRows() {
        jdbc.update("DELETE FROM lesson_generation_request");
        jdbc.update("DELETE FROM lesson_outcome");
        jdbc.update("DELETE FROM syllabus_tree_run");
        jdbc.update("DELETE FROM prompt WHERE section_key <> 'syllabus-tree'");
        String mine = "SELECT id FROM curriculum WHERE category_id IN ('" + CATEGORY + "', '" + OTHER + "')";
        jdbc.update("DELETE FROM document_page WHERE version_id IN (SELECT v.id FROM material_version v JOIN material m"
                + " ON m.id = v.material_id WHERE m.curriculum_id IN (" + mine + "))");
        jdbc.update("DELETE FROM material_version WHERE material_id IN (SELECT id FROM material WHERE curriculum_id IN ("
                + mine + "))");
        jdbc.update("DELETE FROM material WHERE curriculum_id IN (" + mine + ")");
        jdbc.update("DELETE FROM curriculum WHERE category_id IN ('" + CATEGORY + "', '" + OTHER + "')");
    }

    /** The starting syllabus prompt comes with the database; it is added again if another test class cleared it. */
    void treePrompt() throws Exception {
        if (jdbc.queryForObject("SELECT count(*) FROM prompt WHERE section_key = 'syllabus-tree'", Integer.class) > 0) {
            return;
        }
        Map<String, Object> version = new HashMap<>();
        version.put("systemInstruction", "You turn an exam syllabus into the outline of a course. You copy; you never invent.");
        version.put("userTemplate", "Syllabus: {{material_title}}\n{{instructions}}\n\n<syllabus>\n{{syllabus}}\n</syllabus>");
        version.put("maxOutputTokens", 16000);
        Map<String, Object> body = new HashMap<>();
        body.put("sectionKey", "syllabus-tree");
        body.put("key", "syllabus-tree");
        body.put("name", "Chapters and subtopics from a syllabus");
        body.put("scopeLevel", "GLOBAL");
        body.put("version", version);
        call(post("/api/admin/ai/prompts"), body, 201);
    }

    /** AS Level › Cell Structure › 1.1 The microscope…, made by hand (no ids). */
    String tree() {
        return """
                {"levels": [
                   {"depth": 0, "key": "level", "name": "AS Level", "holdsDisplaySettings": false, "holdsSections": false},
                   {"depth": 1, "key": "chapter", "name": "Chapter", "holdsDisplaySettings": true, "holdsSections": false},
                   {"depth": 2, "key": "subtopic", "name": "Subtopic", "holdsDisplaySettings": false, "holdsSections": true}],
                 "nodes": [
                   {"id": "%s", "parentId": null, "depth": 0, "title": "AS Level", "externalId": null},
                   {"id": "%s", "parentId": "%s", "depth": 1, "title": "Cell Structure", "externalId": %s},
                   {"id": "%s", "parentId": "%s", "depth": 2, "title": "1.1 The microscope in cell studies",
                    "externalId": %s}]}"""
                .formatted(AS, CELLS, AS, imported.contains("1") ? "\"1\"" : "null", MICROSCOPE, CELLS,
                        imported.contains("1.1") ? "\"1.1\"" : "null");
    }

    @Test
    void theTreeIsReadFromTheSyllabusAndAddedOnlyWhenApplied() throws Exception {
        Map<String, Object> run = Map.of("categoryId", CATEGORY, "parentNodeId", AS, "materialId", syllabus,
                "instructions", "AS Level chapters only");

        // the category's approved syllabus is offered; another category's never is
        UUID foreign = syllabus(OTHER, "Another board's syllabus", "APPROVED");
        JsonNode list = tree(call(get("/api/admin/ai/categories/" + CATEGORY + "/syllabi"), null, 200));
        assertThat(list).hasSize(1);
        assertThat(list.get(0).get("pages").asInt()).isEqualTo(2);
        Map<String, Object> wrong = new HashMap<>(run);
        wrong.put("materialId", foreign);
        call(post("/api/admin/ai/syllabus-trees/plan"), wrong, 400);

        // no writing model yet
        JsonNode blocked = tree(call(post("/api/admin/ai/syllabus-trees/plan"), run, 200));
        assertThat(blocked.get("blockedReason").asString()).contains("No model");
        writer();
        JsonNode plan = tree(call(post("/api/admin/ai/syllabus-trees/plan"), run, 200));
        assertThat(plan.get("blockedReason").isNull()).isTrue();
        assertThat(plan.get("pages").asInt()).isEqualTo(2);
        assertThat(plan.get("promptName").asString()).isEqualTo("Chapters and subtopics from a syllabus");

        FakeAi.answer(GENERATE, r -> reply("```json\n" + OUTLINE + "\n```"));
        String id = tree(call(post("/api/admin/ai/syllabus-trees"), run, 202)).get("id").asString();
        runJobs();
        JsonNode done = tree(call(get("/api/admin/ai/syllabus-trees/" + id), null, 200));
        assertThat(done.get("status").asString()).as(done.toString()).isEqualTo("SUCCEEDED");
        assertThat(done.get("validation").toString()).contains("1 of 6 titles weren't found");
        assertThat(done.get("output").get("chapters").get(0).get("subtopics").get(0).get("title").asString())
                .isEqualTo("The microscope in cell studies");
        // what the model saw: the pages as data, the admin's words, and the fixed output format
        String sent = FakeAi.requests().stream().filter(r -> r.path().equals(GENERATE)).findFirst().orElseThrow()
                .body().toString();
        assertThat(sent).contains("<syllabus>").contains("[Page 1]").contains("AS Level chapters only")
                .contains("Output format (required by the platform)");

        // nothing in the tree yet; the preview matches the items made by hand
        assertThat(FakeCatalog.lessons().stream().filter(r -> r.path().endsWith("/tree-import"))).isEmpty();
        JsonNode preview = tree(call(get("/api/admin/ai/syllabus-trees/" + id + "/preview"), null, 200));
        Map<String, String> matches = new HashMap<>();
        preview.get("items").forEach(i -> matches.put(i.get("number").asString(), i.get("match").asString()
                + (i.get("found").asBoolean() ? "" : "?")));
        assertThat(matches).containsEntry("1", "MATCH").containsEntry("1.1", "MATCH").containsEntry("1.2", "NEW")
                .containsEntry("2", "NEW").containsEntry("2.9", "NEW?");
        JsonNode first = preview.get("items").get(1);
        assertThat(first.get("nodeId").asString()).isEqualTo(MICROSCOPE.toString());
        assertThat(first.get("outcomes").get(0).get("text").asString()).startsWith("make temporary preparations");
        assertThat(first.get("outcomes").get(0).get("found").asBoolean()).isTrue(); // across the PDF's line break

        // apply what was ticked: the invented 2.9 stays out; 2.1 without its chapter can't go in
        JsonNode applied = tree(call(post("/api/admin/ai/syllabus-trees/" + id + "/apply"),
                Map.of("include", List.of("1", "1.1", "1.2", "2.1"), "keepTitles", true), 200));
        assertThat(applied.get("subtopicsWithOutcomes").asInt()).isEqualTo(2);
        FakeCatalog.Request req = FakeCatalog.lessons().stream().filter(r -> r.path().endsWith("/tree-import"))
                .findFirst().orElseThrow();
        assertThat(req.json().get("keepTitles").asBoolean()).isTrue();
        assertThat(req.json().get("parentNodeId").asString()).isEqualTo(AS.toString());
        JsonNode nodes = req.json().get("nodes");
        assertThat(nodes).hasSize(3);
        assertThat(nodes.get(0).get("nodeId").asString()).isEqualTo(CELLS.toString());
        assertThat(nodes.get(0).get("title").asString()).isEqualTo("1. Cell structure");
        assertThat(nodes.get(1).get("nodeId").asString()).isEqualTo(MICROSCOPE.toString());
        assertThat(nodes.get(1).get("description").asString()).contains("Learning outcomes:")
                .contains("• calculate magnification");
        assertThat(nodes.get(2).get("title").asString()).isEqualTo("1.2 Cells as the basic units of living organisms");
        assertThat(nodes.get(2).has("nodeId") && !nodes.get(2).get("nodeId").isNull()).isFalse();
        assertThat(jdbc.queryForList("SELECT outcome_id FROM lesson_outcome WHERE category_id = ? ORDER BY 1",
                String.class, CATEGORY)).containsExactly("1.1.1", "1.1.2", "1.2.1");
    }

    @Test
    void aReplyThatIsntFromTheSyllabusCantBeApplied() throws Exception {
        writer();
        Map<String, Object> run = Map.of("categoryId", CATEGORY, "parentNodeId", AS, "materialId", syllabus);
        FakeAi.answer(GENERATE, r -> reply("""
                {"chapters": [{"number": "1", "title": "Astrophysics", "subtopics": [
                  {"number": "1.1", "title": "Black holes", "outcomes": ["explain Hawking radiation"]}]}]}"""));
        String id = tree(call(post("/api/admin/ai/syllabus-trees"), run, 202)).get("id").asString();
        runJobs();
        JsonNode r = tree(call(get("/api/admin/ai/syllabus-trees/" + id), null, 200));
        assertThat(r.get("status").asString()).isEqualTo("FAILED_VALIDATION");
        assertThat(r.get("validation").toString()).contains("None of the titles appear");
        call(post("/api/admin/ai/syllabus-trees/" + id + "/apply"), Map.of("include", List.of("1")), 409);

        // the chapters must go in the level above them, and a syllabus must be approved
        Map<String, Object> noParent = new HashMap<>(run);
        noParent.remove("parentNodeId");
        call(post("/api/admin/ai/syllabus-trees/plan"), noParent, 400);
        Map<String, Object> pending = new HashMap<>(run);
        pending.put("materialId", syllabus(CATEGORY, "Draft syllabus", "PENDING"));
        call(post("/api/admin/ai/syllabus-trees/plan"), pending, 400);
        // a page range past the end
        Map<String, Object> pages = new HashMap<>(run);
        pages.put("pageFrom", 3);
        call(post("/api/admin/ai/syllabus-trees/plan"), pages, 400);
    }

    @Test
    void sectionsAreWrittenFromTheSubtopicsOutcomesWithoutAPackage() throws Exception {
        appliedOutline();
        UUID learnTopic = UUID.randomUUID();
        UUID written = UUID.randomUUID();
        UUID created = UUID.randomUUID();
        AtomicInteger topicsMade = new AtomicInteger();
        FakeCatalog.answerLessons(r -> {
            String path = r.path();
            if (path.endsWith("/tree")) {
                return new FakeCatalog.Reply(200, tree());
            }
            if (path.endsWith("/sections")) {
                return new FakeCatalog.Reply(200, """
                        {"sections": [{"key": "learn", "name": "Learn", "contentTypes": ["heading", "paragraph", "list"]},
                                      {"key": "memory-booster", "name": "Memory Booster",
                                       "contentTypes": ["heading", "paragraph", "list"]},
                                      {"key": "exam-tips", "name": "Exam Tips", "contentTypes": ["paragraph"]}]}""");
            }
            if (path.endsWith("/nodes/" + MICROSCOPE + "/topics") && r.json() == null) {
                // Learn has no topic yet; Memory Booster has one that is written already; Exam Tips is turned off here
                return new FakeCatalog.Reply(200, """
                        {"nodeId": "%s", "sections": [
                          {"section": {"sectionId": "%s", "key": "learn", "categoryName": "Learn",
                                       "effective": {"enabled": true, "name": "Learn"}}, "topics": []},
                          {"section": {"sectionId": "%s", "key": "memory-booster", "categoryName": "Memory Booster",
                                       "effective": {"enabled": true, "name": "Memory Booster"}},
                           "topics": [{"id": "%s", "title": "Recall", "enabled": true}]},
                          {"section": {"sectionId": "%s", "key": "exam-tips", "categoryName": "Exam Tips",
                                       "effective": {"enabled": false, "name": "Exam Tips"}}, "topics": []}]}"""
                        .formatted(MICROSCOPE, learnTopic, UUID.randomUUID(), written, UUID.randomUUID()));
            }
            if (path.endsWith("/nodes/" + MICROSCOPE + "/topics")) {
                topicsMade.incrementAndGet();
                assertThat(r.json().get("title").asString()).isEqualTo("The microscope in cell studies");
                return new FakeCatalog.Reply(201, "{\"id\": \"" + created + "\"}");
            }
            if (path.endsWith("/topics/" + written + "/document")) {
                return new FakeCatalog.Reply(200, topic(written, "memory-booster", "{\"versions\": [{\"number\": 1,"
                        + " \"status\": \"PUBLISHED\"}]}"));
            }
            if (path.endsWith("/topics/" + created + "/document")) {
                return new FakeCatalog.Reply(200, topic(created, "learn", "null"));
            }
            return null;
        });
        writer();
        prompt("learn", "learn-page");
        prompt("memory-booster", "memory-page");

        Map<String, Object> body = Map.of("categoryId", CATEGORY, "nodeId", CELLS, "qualification", "AS");
        JsonNode plan = tree(call(post("/api/admin/ai/lesson-generations/node-plan"), body, 200));
        assertThat(plan.get("blockedReason").isNull()).as(plan.toString()).isTrue();
        assertThat(plan.get("requests").asInt()).isEqualTo(1);
        assertThat(plan.get("items")).hasSize(2);
        JsonNode learn = plan.get("items").get(0);
        assertThat(learn.get("newTopic").asBoolean()).isTrue();
        assertThat(learn.get("evidenceLabel").asString()).startsWith("Syllabus outcomes and books");
        assertThat(plan.get("items").get(1).get("written").asBoolean()).isTrue();
        assertThat(topicsMade.get()).isZero(); // the plan changes nothing

        FakeAi.answer(GENERATE, r -> reply("""
                {"blocks": [{"type": "heading", "level": 2, "text": "Making a temporary mount"},
                            {"type": "paragraph", "text": "Use a thin section so light passes through."}],
                 "citations": ["1.1.1"], "objectives": ["1.1.1"]}"""));
        JsonNode batch = tree(call(post("/api/admin/ai/lesson-generations/node"), body, 202));
        assertThat(batch.get("requests").asInt()).isEqualTo(1);
        assertThat(batch.get("topicsCreated").asInt()).isEqualTo(1);
        assertThat(topicsMade.get()).isOne();
        runJobs();
        JsonNode list = tree(call(get("/api/admin/ai/lesson-generations").param("batchId",
                batch.get("batchId").asString()), null, 200));
        assertThat(list).hasSize(1);
        JsonNode done = list.get(0);
        assertThat(done.get("status").asString()).as(done.toString()).isEqualTo("SUCCEEDED");
        assertThat(done.get("sectionTopicId").asString()).isEqualTo(created.toString());
        assertThat(done.get("packageCode").asString()).isEqualTo("SYLLABUS");
        assertThat(ids(done.get("retrievedIds"))).containsExactly("1.1.1", "1.1.2");
        assertThat(jdbc.queryForObject("SELECT evidence_source FROM lesson_generation_request", String.class))
                .isEqualTo("SYLLABUS");
        String sent = FakeAi.requests().stream().filter(r -> r.path().equals(GENERATE)).findFirst().orElseThrow()
                .body().toString();
        assertThat(sent).contains("<evidence id=\\\"1.1.1\\\"").contains("make temporary preparations");

        // asking for neither or both lists is refused
        call(get("/api/admin/ai/lesson-generations"), null, 400);
    }

    @Test
    void readingTheOutlineIsStrict() {
        SyllabusOutline.Result r = SyllabusOutline.read(JSON, """
                {"chapters": [
                  {"number": 1, "title": "Cell structure", "subtopics": [
                    {"number": "2.1", "title": "In the wrong chapter"},
                    {"number": "1.1", "title": "The microscope in cell studies",
                     "outcomes": [{"text": "(a) calculate magnification of drawings and images"}, ""]},
                    {"number": "1.1", "title": "The same number twice"}]},
                  {"number": "", "title": "No number"}]}""", PAGES);
        assertThat(r.passed()).isTrue();
        assertThat(r.chapters()).isOne();
        assertThat(r.subtopics()).isOne();
        JsonNode st = r.output().get("chapters").get(0).get("subtopics").get(0);
        assertThat(st.get("outcomes")).hasSize(1);
        assertThat(st.get("outcomes").get(0).get("text").asString()).isEqualTo("calculate magnification of drawings and images");
        assertThat(r.problems().stream().map(SyllabusOutline.Check::code))
                .contains("BAD_SUBTOPIC", "BAD_CHAPTER");
        assertThat(SyllabusOutline.read(JSON, "not json", PAGES).passed()).isFalse();
        assertThat(SyllabusOutline.read(JSON, "{\"chapters\": []}", PAGES).passed()).isFalse();
    }

    // --- helpers -------------------------------------------------------------------------------------------------------

    /** The outline above, applied: 1.1 and 1.2 have outcomes and content-service knows 1 and 1.1. */
    void appliedOutline() throws Exception {
        writer();
        FakeAi.answer(GENERATE, r -> reply(OUTLINE));
        String id = tree(call(post("/api/admin/ai/syllabus-trees"), Map.of("categoryId", CATEGORY, "parentNodeId", AS,
                "materialId", syllabus), 202)).get("id").asString();
        runJobs();
        call(post("/api/admin/ai/syllabus-trees/" + id + "/apply"), Map.of("include", List.of("1", "1.1", "1.2")), 200);
        resetAi();
    }

    String topic(UUID topicId, String section, String document) {
        return """
                {"topic": {"topicId": "%s", "title": "The microscope in cell studies", "description": null,
                  "nodeId": "%s", "nodeTitle": "1.1 The microscope in cell studies", "nodeExternalId": "1.1",
                  "sectionId": "%s", "sectionKey": "%s", "sectionName": "Learn", "categoryId": "%s",
                  "allowedBlocks": ["heading", "paragraph", "list"]},
                 "document": %s, "media": {}}""".formatted(topicId, MICROSCOPE, UUID.randomUUID(), section, CATEGORY,
                document);
    }

    UUID syllabus(UUID category, String title, String approval) {
        UUID curriculum = UUID.randomUUID();
        jdbc.update("INSERT INTO curriculum (id, board, level, subject, category_id) VALUES (?, 'Cambridge', ?, 'Biology', ?)",
                curriculum, "AS " + curriculum, category);
        UUID material = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO material (id, curriculum_id, title, material_type, source, licence, approval_status,
                                      approved_at)
                VALUES (?, ?, ?, 'SYLLABUS', 'Cambridge website', 'Cambridge licence', ?,
                        CASE WHEN ? = 'APPROVED' THEN now() END)""",
                material, curriculum, title, approval, approval);
        UUID version = UUID.randomUUID();
        String hex = UUID.randomUUID().toString().replace("-", "");
        jdbc.update("""
                INSERT INTO material_version (id, material_id, version_no, storage_key, original_filename, file_type,
                                              size_bytes, sha256, processing_status)
                VALUES (?, ?, 1, ?, 'syllabus.pdf', 'PDF', 1000, ?, 'COMPLETED')""",
                version, material, hex + ".pdf", hex + hex);
        String[] half = PAGES.split("2 Biological molecules");
        jdbc.update("INSERT INTO document_page (version_id, page_no, text, char_count) VALUES (?, 1, ?, ?)",
                version, half[0], half[0].length());
        String second = "2 Biological molecules" + half[1];
        jdbc.update("INSERT INTO document_page (version_id, page_no, text, char_count) VALUES (?, 2, ?, ?)",
                version, second, second.length());
        return material;
    }

    void prompt(String section, String key) throws Exception {
        Map<String, Object> version = new HashMap<>();
        version.put("systemInstruction", "You write Cambridge lessons. {{level_limits}}");
        version.put("userTemplate", "Write the {{section_name}} topic “{{topic_title}}” for {{subtopic_id}}.\n"
                + "Outcomes:\n{{objectives}}\n{{evidence}}");
        Map<String, Object> body = new HashMap<>();
        body.put("sectionKey", section);
        body.put("key", key);
        body.put("name", key);
        body.put("scopeLevel", "CATEGORY");
        body.put("categoryId", CATEGORY.toString());
        body.put("version", version);
        call(post("/api/admin/ai/prompts"), body, 201);
    }

    void writer() throws Exception {
        if (jdbc.queryForObject("SELECT count(*) FROM ai_model WHERE model = 'gemini-test'", Integer.class) > 0) {
            return;
        }
        String body = "{\"provider\": \"GEMINI\", \"model\": \"gemini-test\", \"displayName\": \"Gemini free\","
                + " \"forText\": true, \"free\": true}";
        String id = JsonPath.read(call(post("/api/admin/ai/models"), JSON.readTree(body), 201).getContentAsString(), "$.id");
        mvc.perform(put("/api/admin/ai/settings/tasks/GENERATION").header("Authorization", "Bearer " + ADMIN)
                .header("If-Match", "0").contentType(MediaType.APPLICATION_JSON).content("{\"modelId\": \"" + id + "\"}"));
    }

    void runJobs() {
        while (JobsForTests.runQueued(jobs, runner) > 0) {
            // the run
        }
    }

    static FakeAi.Reply reply(String text) {
        return new FakeAi.Reply(200, JSON.writeValueAsString(Map.of(
                "candidates", List.of(Map.of("content", Map.of("parts", List.of(Map.of("text", text))))),
                "usageMetadata", Map.of("promptTokenCount", 1500, "candidatesTokenCount", 600))));
    }

    static List<String> ids(JsonNode array) {
        List<String> out = new ArrayList<>();
        array.forEach(n -> out.add(n.asString()));
        return out;
    }

    JsonNode tree(MockHttpServletResponse r) throws Exception {
        return JSON.readTree(r.getContentAsString());
    }

    MockHttpServletResponse call(AbstractMockHttpServletRequestBuilder<?> request, Object body, int expected)
            throws Exception {
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(body));
        }
        MockHttpServletResponse r = mvc.perform(request.header("Authorization", "Bearer " + ADMIN)).andReturn()
                .getResponse();
        assertThat(r.getStatus()).as(r.getContentAsString()).isEqualTo(expected);
        return r;
    }
}
