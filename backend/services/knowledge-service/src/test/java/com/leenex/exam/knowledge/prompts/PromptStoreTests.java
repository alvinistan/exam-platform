package com.leenex.exam.knowledge.prompts;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.jayway.jsonpath.JsonPath;
import com.leenex.exam.knowledge.FakeCatalog;
import com.leenex.exam.knowledge.KnowledgeTestSupport;
import com.leenex.exam.knowledge.packages.TestPackage;
import com.leenex.exam.platform.security.TestTokens;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import tools.jackson.databind.json.JsonMapper;

/**
 * Learning Phase 6 (ADR-022 §4, DESIGN §5.2): prompts per section with scopes, immutable versions, rollback,
 * precedence, category isolation, a variable whitelist, and the package import (P01 with briefs; P02 off).
 */
class PromptStoreTests extends KnowledgeTestSupport {

    static final String ADMIN = TestTokens.admin(UUID.randomUUID());
    static final JsonMapper JSON = JsonMapper.shared();
    static final UUID CAMBRIDGE = UUID.randomUUID();
    static final UUID SCHOOL = UUID.randomUUID();
    // Cambridge's lesson tree, as content-service would answer it
    static final UUID BIOLOGY = UUID.randomUUID();
    static final UUID C01 = UUID.randomUUID();
    static final UUID C02 = UUID.randomUUID();
    static final UUID S01 = UUID.randomUUID();
    static final UUID S02 = UUID.randomUUID();
    static final UUID S03 = UUID.randomUUID();

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM lesson_generation_request");
        jdbc.update("DELETE FROM prompt");
        jdbc.update("DELETE FROM knowledge_package");
        FakeCatalog.reset();
        FakeCatalog.answerLessons(r -> {
            String path = r.path();
            boolean cambridge = path.contains(CAMBRIDGE.toString());
            if (path.endsWith("/sections")) {
                return new FakeCatalog.Reply(200, cambridge
                        ? "{\"sections\": [{\"key\": \"learn\", \"name\": \"Learn\"}, {\"key\": \"memory-booster\","
                        + " \"name\": \"Memory Booster\"}, {\"key\": \"exam-practice\", \"name\": \"Exam Practice\"}]}"
                        : "{\"sections\": [{\"key\": \"learn\", \"name\": \"Learn\"}]}");
            }
            if (path.endsWith("/tree")) {
                return new FakeCatalog.Reply(200, cambridge ? tree() : "{\"levels\": [], \"nodes\": []}");
            }
            return null;
        });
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
                   {"id": "%s", "parentId": "%s", "depth": 1, "title": "Biological molecules", "externalId": "C02"},
                   {"id": "%s", "parentId": "%s", "depth": 2, "title": "Microscope images", "externalId": "C01-S01"},
                   {"id": "%s", "parentId": "%s", "depth": 2, "title": "Magnification", "externalId": "C01-S02"},
                   {"id": "%s", "parentId": "%s", "depth": 2, "title": "Food tests", "externalId": "C02-S01"}]}"""
                .formatted(BIOLOGY, C01, BIOLOGY, C02, BIOLOGY, S01, C01, S02, C01, S03, C02);
    }

    @Test
    void aPromptIsCreatedWithItsFirstVersionAndChecked() throws Exception {
        MockHttpServletResponse r = create("learn", "core-explanation", "CATEGORY", CAMBRIDGE, null,
                version("You write {{section_name}} pages.", "Explain {{subtopic_title}}.\n{{evidence}}"), 201);
        assertThat(this.<Integer>read(r, "$.prompt.currentVersion")).isEqualTo(1);
        assertThat(this.<List<String>>read(r, "$.current.variables")).containsExactly("section_name", "subtopic_title",
                "evidence");
        assertThat(this.<Boolean>read(r, "$.prompt.ready")).isTrue();

        // same section, key and scope: one prompt only
        create("learn", "core-explanation", "CATEGORY", CAMBRIDGE, null, version("x", "y"), 409);
        // only listed variables
        MockHttpServletResponse bad = create("learn", "other", "CATEGORY", CAMBRIDGE, null,
                version("x", "Read {{student_email}} and {{ secret }}"), 400);
        assertThat(bad.getContentAsString()).contains("{{student_email}}").contains("{{secret}}");
        // the section must be the category's
        create("calculation-master", "worked", "CATEGORY", CAMBRIDGE, null, version("x", "y"), 400);
        create("learn", "Not A Key", "CATEGORY", CAMBRIDGE, null, version("x", "y"), 400);
        // a JSON prompt needs a valid, self-contained schema; lesson blocks need none
        Map<String, Object> json = version("x", "y");
        json.put("outputFormat", "JSON");
        create("learn", "json-1", "CATEGORY", CAMBRIDGE, null, json, 400);
        json.put("outputSchema", Map.of("type", "object", "properties", Map.of("a", Map.of("$ref",
                "https://example.com/s.json"))));
        create("learn", "json-1", "CATEGORY", CAMBRIDGE, null, json, 400);
        json.put("outputSchema", Map.of("type", "object", "required", List.of("title")));
        create("learn", "json-1", "CATEGORY", CAMBRIDGE, null, json, 201);
        Map<String, Object> blocks = version("x", "y");
        blocks.put("outputSchema", Map.of("type", "object"));
        create("learn", "blocks-1", "CATEGORY", CAMBRIDGE, null, blocks, 400);
        Map<String, Object> hot = version("x", "y");
        hot.put("temperature", 3);
        create("learn", "hot", "CATEGORY", CAMBRIDGE, null, hot, 400);
        // a global prompt needs no category
        create("learn", "core-explanation", "GLOBAL", null, null, version("Global.", "Explain."), 201);
        call(get("/api/admin/ai/prompts").param("categoryId", CAMBRIDGE.toString()), null, 403, TestTokens.student(UUID.randomUUID()));
    }

    @Test
    void versionsNeverChangeAndRollbackPointsAtAnOlderOne() throws Exception {
        String id = read(create("learn", "core-explanation", "CATEGORY", CAMBRIDGE, null,
                version("First.", "One {{subtopic_title}}"), 201), "$.prompt.id");
        MockHttpServletResponse v2 = call(post("/api/admin/ai/prompts/" + id + "/versions"),
                version("Second.", "Two {{subtopic_title}}"), 201);
        assertThat(this.<Integer>read(v2, "$.prompt.currentVersion")).isEqualTo(2);
        assertThat(this.<List<Integer>>read(v2, "$.versions[*].number")).containsExactly(2, 1);
        String first = read(v2, "$.versions[1].id");

        assertThatThrownBy(() -> jdbc.update("UPDATE prompt_version SET user_template = 'changed' WHERE id = ?::uuid",
                first)).hasMessageContaining("immutable");

        MockHttpServletResponse back = call(post("/api/admin/ai/prompts/" + id + "/rollback"), Map.of("versionId", first),
                200);
        assertThat(this.<Integer>read(back, "$.prompt.currentVersion")).isEqualTo(1);
        assertThat(this.<String>read(back, "$.current.systemInstruction")).isEqualTo("First.");
        assertThat(this.<Integer>read(back, "$.versions.length()")).isEqualTo(2);
        // another prompt's version can't be used
        String other = read(create("learn", "key-concepts", "CATEGORY", CAMBRIDGE, null, version("x", "y"), 201),
                "$.current.id");
        call(post("/api/admin/ai/prompts/" + id + "/rollback"), Map.of("versionId", other), 404);

        // turning off and on; a stale edit is refused
        call(put("/api/admin/ai/prompts/" + id), Map.of("name", "Core", "enabled", false, "version", 3), 409);
        int version = this.<Integer>read(call(get("/api/admin/ai/prompts/" + id), null, 200), "$.prompt.version");
        MockHttpServletResponse off = call(put("/api/admin/ai/prompts/" + id), Map.of("name", "Core explanation",
                "enabled", false, "version", version), 200);
        assertThat(this.<Boolean>read(off, "$.prompt.enabled")).isFalse();
    }

    @Test
    void theMostSpecificEnabledPromptWinsInsideItsOwnCategory() throws Exception {
        create("learn", "core", "GLOBAL", null, null, version("Global.", "g"), 201);
        create("learn", "core", "CATEGORY", CAMBRIDGE, null, version("Cambridge.", "c"), 201);
        create("learn", "core", "CHAPTER", CAMBRIDGE, C01.toString(), version("Chapter 1.", "ch"), 201);
        String subtopic = read(create("learn", "core", "SUBTOPIC", CAMBRIDGE, S01.toString(), version("S01.", "s"), 201),
                "$.prompt.id");
        create("learn", "core", "SUBJECT", CAMBRIDGE, BIOLOGY.toString(), version("Biology.", "b"), 201);
        create("learn", "core", "QUALIFICATION", CAMBRIDGE, "A_LEVEL", version("A level.", "a"), 201);
        // another category's prompt never applies here
        create("learn", "core", "CATEGORY", SCHOOL, null, version("School.", "x"), 201);
        create("learn", "only-global", "GLOBAL", null, null, version("Only global.", "o"), 201);

        assertThat(chosen(S01, null)).containsEntry("core", "SUBTOPIC").containsEntry("only-global", "GLOBAL");
        assertThat(chosen(S02, null)).containsEntry("core", "CHAPTER");
        assertThat(chosen(S03, null)).containsEntry("core", "SUBJECT");
        // QUALIFICATION ranks below SUBJECT (DESIGN §5.2), so it wins only where no subject prompt applies
        assertThat(chosen(S03, "A_LEVEL")).containsEntry("core", "SUBJECT");
        assertThat(chosen(null, "A_LEVEL")).containsEntry("core", "QUALIFICATION");
        assertThat(chosen(null, null)).containsEntry("core", "CATEGORY");

        // a turned-off prompt steps aside and is listed as overridden
        int version = this.<Integer>read(call(get("/api/admin/ai/prompts/" + subtopic), null, 200), "$.prompt.version");
        call(put("/api/admin/ai/prompts/" + subtopic), Map.of("name", "S01", "enabled", false, "version", version), 200);
        MockHttpServletResponse r = resolve(S01, null);
        assertThat(this.<List<String>>read(r, "$.prompts[?(@.key == 'core')].chosen.scopeLevel")).containsExactly("CHAPTER");
        assertThat(this.<List<String>>read(r, "$.prompts[?(@.key == 'core')].overridden[*].scopeLevel"))
                .containsExactly("SUBTOPIC", "SUBJECT", "CATEGORY", "GLOBAL");
        assertThat(r.getContentAsString()).doesNotContain("School.").doesNotContain(SCHOOL.toString());

        // scope references are checked against the category's own tree
        create("learn", "core", "SUBTOPIC", CAMBRIDGE, C01.toString(), version("x", "y"), 400); // a chapter
        create("learn", "core", "CHAPTER", CAMBRIDGE, UUID.randomUUID().toString(), version("x", "y"), 400);
        create("learn", "core", "QUALIFICATION", CAMBRIDGE, "GCSE", version("x", "y"), 400);
        create("learn", "core", "CURRICULUM", CAMBRIDGE, "no-such-package", version("x", "y"), 400);
    }

    @Test
    void customisingCopiesToANarrowerScopeAndNeverEditsTheOriginal() throws Exception {
        String global = read(create("learn", "core", "GLOBAL", null, null, version("Global.", "g {{brief}}"), 201),
                "$.prompt.id");
        call(put("/api/admin/ai/prompts/" + global + "/briefs/C01-S01"), Map.of("text", "Open with two dots."), 200);
        MockHttpServletResponse copy = call(post("/api/admin/ai/prompts/" + global + "/copy"),
                Map.of("scopeLevel", "CATEGORY", "categoryId", CAMBRIDGE.toString()), 201);
        assertThat(this.<String>read(copy, "$.prompt.copiedFromId")).isEqualTo(global);
        assertThat(this.<String>read(copy, "$.current.systemInstruction")).isEqualTo("Global.");
        assertThat(this.<Integer>read(copy, "$.prompt.briefs")).isOne();
        String category = read(copy, "$.prompt.id");
        call(post("/api/admin/ai/prompts/" + category + "/versions"), version("Cambridge's own.", "c"), 201);
        assertThat(this.<String>read(call(get("/api/admin/ai/prompts/" + global), null, 200), "$.current.systemInstruction"))
                .isEqualTo("Global.");

        // only narrower, and a category's prompt stays in its category
        call(post("/api/admin/ai/prompts/" + category + "/copy"), Map.of("scopeLevel", "GLOBAL"), 400);
        call(post("/api/admin/ai/prompts/" + category + "/copy"), Map.of("scopeLevel", "CATEGORY"), 400);
        call(post("/api/admin/ai/prompts/" + category + "/copy"), Map.of("scopeLevel", "CHAPTER", "categoryId",
                SCHOOL.toString(), "scopeRef", C01.toString()), 400);
        call(post("/api/admin/ai/prompts/" + category + "/copy"), Map.of("scopeLevel", "CHAPTER", "scopeRef",
                C01.toString()), 201);
        call(post("/api/admin/ai/prompts/" + category + "/copy"), Map.of("scopeLevel", "CHAPTER", "scopeRef",
                C01.toString()), 409);
    }

    @Test
    void briefsArchivingAndSafeDeletion() throws Exception {
        String id = read(create("learn", "core", "CATEGORY", CAMBRIDGE, null, version("x", "{{brief}}"), 201),
                "$.prompt.id");
        call(put("/api/admin/ai/prompts/" + id + "/briefs/C01-S02"), Map.of("text", "Compare enlargement."), 200);
        call(put("/api/admin/ai/prompts/" + id + "/briefs/C01-S02"), Map.of("text", "Use {{evidence}} here."), 400);
        call(put("/api/admin/ai/prompts/" + id + "/briefs/bad id"), Map.of("text", "x"), 400);
        assertThat(this.<List<String>>read(call(get("/api/admin/ai/prompts/" + id + "/briefs"), null, 200),
                "$[*].nodeExternalId")).containsExactly("C01-S02");
        call(delete("/api/admin/ai/prompts/" + id + "/briefs/C01-S02"), null, 204);
        call(delete("/api/admin/ai/prompts/" + id + "/briefs/C01-S02"), null, 404);

        MockHttpServletResponse archived = call(post("/api/admin/ai/prompts/" + id + "/archive"), null, 200);
        assertThat(this.<String>read(archived, "$.prompt.status")).isEqualTo("ARCHIVED");
        assertThat(this.<Boolean>read(archived, "$.prompt.enabled")).isFalse();
        assertThat(this.<List<Object>>read(call(get("/api/admin/ai/prompts").param("categoryId", CAMBRIDGE.toString()),
                null, 200), "$")).isEmpty();
        int version = this.<Integer>read(archived, "$.prompt.version");
        call(put("/api/admin/ai/prompts/" + id), Map.of("name", "Core", "enabled", true, "version", version), 409);
        call(post("/api/admin/ai/prompts/" + id + "/restore"), null, 200);
        call(delete("/api/admin/ai/prompts/" + id), null, 204);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM prompt_version", Integer.class)).isZero();
    }

    @Test
    void thePackagesPromptsBecomeALearnPromptWithBriefsAndP02PromptsTurnedOff() throws Exception {
        String packageId = importPackage();
        MockHttpServletResponse r = call(post("/api/admin/ai/packages/" + packageId + "/prompts"), null, 200);
        assertThat(this.<Integer>read(r, "$.created")).isEqualTo(3); // P01 + two P02 with a subtopic in the tree
        assertThat(this.<Integer>read(r, "$.briefsCreated")).isEqualTo(2);
        assertThat(this.<List<String>>read(r, "$.skipped")).singleElement().asString().startsWith("C09-S01-P02");

        Map<String, Object> learn = jdbc.queryForMap("""
                SELECT p.scope_level, p.enabled, p.source, v.system_instruction, v.user_template FROM prompt p
                  JOIN prompt_version v ON v.id = p.current_version_id WHERE p.key = 'learn-page'""");
        assertThat(learn).containsEntry("scope_level", "CATEGORY").containsEntry("enabled", true)
                .containsEntry("source", "PACKAGE");
        assertThat((String) learn.get("system_instruction")).isEqualTo("Create one complete Learn page.\n\n1. Read the"
                + " chapter master.");
        assertThat((String) learn.get("user_template")).contains("{{brief}}").contains("{{evidence}}");
        assertThat(jdbc.queryForObject("SELECT text FROM prompt_brief WHERE node_external_id = 'C01-S02'", String.class))
                .isEqualTo("**Teaching scope** · Calculate actual size.\n\n**Page prompt** · Open with two dots.");
        assertThat(jdbc.queryForList("SELECT scope_ref || ':' || enabled FROM prompt WHERE key = 'memory-booster-page'"
                + " ORDER BY scope_ref", String.class)).containsExactlyInAnyOrder(S01 + ":false", S02 + ":false");
        // a P02 prompt can't be turned on until its framework is added as the system instruction
        String p02 = jdbc.queryForObject("SELECT id::text FROM prompt WHERE scope_ref = ?", String.class, S02.toString());
        call(put("/api/admin/ai/prompts/" + p02), Map.of("name", "Memory Booster", "enabled", true, "version", 0), 400);

        // again: nothing changes
        MockHttpServletResponse again = call(post("/api/admin/ai/packages/" + packageId + "/prompts"), null, 200);
        assertThat(this.<Integer>read(again, "$.created")).isZero();
        assertThat(this.<Integer>read(again, "$.unchanged")).isEqualTo(3);
        assertThat(this.<Integer>read(again, "$.briefsUnchanged")).isEqualTo(2);

        // the preview fills what is known now, with the brief and the objectives
        String learnId = jdbc.queryForObject("SELECT id::text FROM prompt WHERE key = 'learn-page'", String.class);
        MockHttpServletResponse preview = call(post("/api/admin/ai/prompts/" + learnId + "/preview"),
                Map.of("nodeId", S01.toString(), "qualification", "AS"), 200);
        String user = read(preview, "$.user");
        assertThat(user).startsWith("Write the Learn page for C01-S01 · Microscope images (chapter C01 · Cell structure).")
                .contains("Prepare a slide first.").contains("1.1.1").contains("AS only")
                .contains("is added here when a lesson is generated");
        call(post("/api/admin/ai/prompts/" + learnId + "/preview"), Map.of("nodeId", C01.toString()), 400);
    }

    // ---- helpers

    String importPackage() throws Exception {
        TestPackage p = new TestPackage();
        p.files.put("PROMPTS/P01_Chapterwise_67_Creation_Prompts.md", """
                # P01 Learn creation prompts

                ## Shared prompt

                Create one complete Learn page.

                1. Read the chapter master.

                ## Chapter 1. Cell Structure

                ### C01-S01 · Microscope images

                **Page prompt** · Prepare a slide first.

                ### C01-S02 · Magnification

                **Teaching scope** · Calculate actual size.

                **Page prompt** · Open with two dots.

                ## Revision record

                1. Checked.
                """);
        p.files.put("PROMPTS/P02/C01_Cell_Structure/C01-S01-P02.md", "# C01-S01-P02\nUnder the P02 framework v3.0, create one Memory Booster.\n");
        p.files.put("PROMPTS/P02/C01_Cell_Structure/C01-S02-P02.md", "# C01-S02-P02\nMagnification booster.\n");
        p.files.put("PROMPTS/P02/C09_Gas_Exchange/C09-S01-P02.md", "# C09-S01-P02\nNot in the tree.\n");
        MockHttpServletResponse r = mvc.perform(multipart("/api/admin/ai/packages")
                        .file(new MockMultipartFile("file", "handover.zip", "application/zip", p.zip()))
                        .param("categoryId", CAMBRIDGE.toString()).param("code", "cambridge-biology-9700")
                        .param("name", "Cambridge Biology 9700").header("Authorization", "Bearer " + ADMIN))
                .andReturn().getResponse();
        assertThat(r.getStatus()).as(r.getContentAsString()).isEqualTo(201);
        return read(r, "$.summary.id");
    }

    static Map<String, Object> version(String system, String user) {
        Map<String, Object> v = new HashMap<>();
        v.put("systemInstruction", system);
        v.put("userTemplate", user);
        return v;
    }

    MockHttpServletResponse create(String section, String key, String scope, UUID categoryId, String ref,
                                   Map<String, Object> version, int expected) throws Exception {
        Map<String, Object> body = new HashMap<>();
        body.put("sectionKey", section);
        body.put("key", key);
        body.put("name", key);
        body.put("scopeLevel", scope);
        body.put("categoryId", categoryId == null ? null : categoryId.toString());
        body.put("scopeRef", ref);
        body.put("version", version);
        return call(post("/api/admin/ai/prompts"), body, expected);
    }

    MockHttpServletResponse resolve(UUID node, String qualification) throws Exception {
        var request = get("/api/admin/ai/prompts/resolve").param("categoryId", CAMBRIDGE.toString())
                .param("sectionKey", "learn");
        if (node != null) {
            request.param("nodeId", node.toString());
        }
        if (qualification != null) {
            request.param("qualification", qualification);
        }
        return call(request, null, 200);
    }

    Map<String, String> chosen(UUID node, String qualification) throws Exception {
        MockHttpServletResponse r = resolve(node, qualification);
        Map<String, String> chosen = new HashMap<>();
        List<Map<String, Object>> prompts = read(r, "$.prompts");
        for (Map<String, Object> p : prompts) {
            @SuppressWarnings("unchecked")
            Map<String, Object> c = (Map<String, Object>) p.get("chosen");
            chosen.put((String) p.get("key"), c == null ? null : (String) c.get("scopeLevel"));
        }
        return chosen;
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

    <T> T read(MockHttpServletResponse r, String path) throws Exception {
        return JsonPath.read(r.getContentAsString(), path);
    }
}
