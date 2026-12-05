package com.leenex.exam.knowledge.packages;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.jayway.jsonpath.JsonPath;
import com.leenex.exam.knowledge.FakeCatalog;
import com.leenex.exam.knowledge.KnowledgeTestSupport;
import com.leenex.exam.platform.security.TestTokens;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import tools.jackson.databind.node.ObjectNode;

/** Learning Phase 3 (ADR-022): checked, idempotent, all-or-nothing import of knowledge packages, kept per category. */
class PackageImportTests extends KnowledgeTestSupport {

    static final String ADMIN = TestTokens.admin(UUID.randomUUID());
    static final UUID CAMBRIDGE = UUID.randomUUID();

    @BeforeEach
    void clean() {
        jdbc.update("DELETE FROM knowledge_package");
        FakeCatalog.reset();
    }

    @Test
    void aValidPackageIsImportedWithItsIdsAndEveryFileHashed() throws Exception {
        MockHttpServletResponse r = upload(CAMBRIDGE, "cambridge-biology-9700", new TestPackage().zip(), 201);
        assertThat((Boolean) read(r, "$.created")).isTrue();
        assertThat((Boolean) read(r, "$.report.passed")).isTrue();
        assertThat((List<String>) read(r, "$.report.checks[*].id")).containsExactly("FILES", "SCHEMA", "COUNTS", "UNIQUE",
                "HASHES", "MANIFEST_HASHES", "STATUS", "ANCHORS", "REFERENCES");
        assertThat((String) read(r, "$.summary.status")).isEqualTo("ACTIVE");
        assertThat((String) read(r, "$.summary.version")).isEqualTo("1.1");
        assertThat((Integer) read(r, "$.summary.knowledgeUnits")).isEqualTo(4);
        assertThat((Integer) read(r, "$.report.counts.mandatoryPrerequisites")).isEqualTo(1);

        UUID id = UUID.fromString(read(r, "$.summary.id"));
        assertThat(jdbc.queryForList("SELECT knowledge_id FROM knowledge_unit WHERE package_id = ? ORDER BY 1", String.class, id))
                .containsExactly("C01-S01-K001", "C01-S01-K002", "C01-S02-K001", "C02-S01-K001");
        assertThat(jdbc.queryForList("SELECT kind || ':' || mandatory FROM knowledge_link WHERE package_id = ? ORDER BY 1",
                String.class, id)).containsExactly("CROSS_CHAPTER:false", "PREREQUISITE:true", "WITHIN_CHAPTER:false");
        assertThat(jdbc.queryForObject("SELECT knowledge_ids FROM syllabus_coverage WHERE package_id = ? AND objective_id = '1.1.1'",
                String.class, id)).isEqualTo("{C01-S01-K001,C01-S01-K002}");
        // history, developer documents and scripts are recorded by hash only, never stored as knowledge
        assertThat(jdbc.queryForList("SELECT path FROM package_file WHERE package_id = ? AND content IS NULL ORDER BY 1",
                String.class, id)).containsExactly("AUDIT_HISTORY/PRE_AUTH_QA.md", "PROMPTS/README.md",
                "START_HERE_DEVELOPERS.md", "verify_handover.py");
        assertThat(jdbc.queryForObject("SELECT role FROM package_file WHERE package_id = ? AND path = 'PROMPTS/P01_Learn.md'",
                String.class, id)).isEqualTo("PROMPT");

        MockHttpServletResponse detail = call(get("/api/admin/ai/packages/" + id), 200);
        assertThat((List<String>) read(detail, "$.chapters[*].chapterId")).containsExactly("C01", "C02");
        assertThat((List<Integer>) read(detail, "$.chapters[0].subtopics[*].knowledgeUnits")).containsExactly(2, 1);
        MockHttpServletResponse units = call(get("/api/admin/ai/packages/" + id + "/subtopics/C01-S02/knowledge"), 200);
        assertThat((List<String>) read(units, "$[*].qualificationLevel")).containsExactly("A_LEVEL");
    }

    @Test
    void importingTheSamePackageAgainChangesNothing() throws Exception {
        byte[] zip = new TestPackage().zip();
        upload(CAMBRIDGE, "cambridge-biology-9700", zip, 201);
        MockHttpServletResponse again = upload(CAMBRIDGE, "cambridge-biology-9700", zip, 200);
        assertThat((Boolean) read(again, "$.created")).isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM knowledge_package", Integer.class)).isOne();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM knowledge_unit", Integer.class)).isEqualTo(4);
    }

    @Test
    void theSameVersionWithOtherFilesOrInAnotherCategoryIsRefused() throws Exception {
        upload(CAMBRIDGE, "cambridge-biology-9700", new TestPackage().zip(), 201);
        upload(CAMBRIDGE, "cambridge-biology-9700", new TestPackage().with(p -> p.manifest.put("date", "2026-12-09")).zip(), 409);
        upload(UUID.randomUUID(), "cambridge-biology-9700", new TestPackage().zip(), 409);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM knowledge_package", Integer.class)).isOne();
    }

    @Test
    void aBrokenPackageIsRefusedWithItsReportAndNothingIsStored() throws Exception {
        expectFailure(new TestPackage().with(p -> p.registry.remove("version")), "SCHEMA");
        expectFailure(new TestPackage().with(p -> p.unit(1).put("knowledge_id", "C01-S01-K001")), "UNIQUE");
        expectFailure(new TestPackage().with(p -> p.unit(3).putArray("prerequisite_knowledge_ids").add("C09-S01-K001")),
                "REFERENCES");
        expectFailure(new TestPackage().with(p -> ((ObjectNode) p.prerequisites.get("dependencies").get(0))
                .put("prerequisite_knowledge_id", "C01-S09-K001")), "REFERENCES");
        expectFailure(new TestPackage().with(p -> p.tampered.put("CHAPTER_MASTERS/C02_master.md", "# changed\n")), "HASHES");
        expectFailure(new TestPackage().with(p -> p.tampered.put(PackageValidator.COVERAGE, "syllabus_objective_id\n")),
                "MANIFEST_HASHES");
        expectFailure(new TestPackage().with(p -> p.unit(2).put("approval_status", "BLOCKED")), "STATUS");
        expectFailure(new TestPackage().with(p -> p.unit(0).put("source_line", 3)), "ANCHORS");
        expectFailure(new TestPackage().with(p -> ((ObjectNode) p.manifest.get("totals")).put("knowledge", 391)), "COUNTS");
        expectFailure(new TestPackage().with(p -> p.files.remove("CHAPTER_MASTERS/C01_master.md")), "HASHES");
        // a schema that would make the server fetch an outside address is refused
        expectFailure(new TestPackage().with(p -> p.schema.put("$ref", "https://attacker.example/schema.json")), "SCHEMA");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM knowledge_package", Integer.class)).isZero();
    }

    @Test
    void unsafeOrUnrelatedZipsAreRefused() throws Exception {
        MockHttpServletResponse slip = upload(CAMBRIDGE, "pkg", new TestPackage().with(p -> p.rawEntries.put("../../evil.sh", "x"))
                .zip(), 400);
        assertThat(slip.getContentAsString()).contains("unsafe path");
        upload(CAMBRIDGE, "pkg", "not a zip".getBytes(), 400);
        MockHttpServletResponse unrelated = upload(CAMBRIDGE, "pkg", new TestPackage().with(p -> p.rawEntries.put("other.txt", "x"))
                .zip(), 201);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM package_file WHERE path = 'other.txt'", Integer.class))
                .as("files outside the package root are ignored").isZero();
        assertThat(unrelated.getStatus()).isEqualTo(201);
        call(multipart("/api/admin/ai/packages").file(new MockMultipartFile("file", "p.zip", "application/zip",
                new TestPackage().zip())).param("categoryId", CAMBRIDGE.toString()).param("code", "Bad Code!")
                .param("name", "x"), 400);
    }

    @Test
    void aNewVersionBecomesActiveAndAnOlderOneCanBeRestored() throws Exception {
        UUID v11 = UUID.fromString(read(upload(CAMBRIDGE, "cambridge-biology-9700", new TestPackage().zip(), 201), "$.summary.id"));
        UUID v12 = UUID.fromString(read(upload(CAMBRIDGE, "cambridge-biology-9700", new TestPackage().with(p -> {
            p.registry.put("version", "1.2");
            p.unit(0).put("concept_title", "Prepare a wet mount");
        }).zip(), 201), "$.summary.id"));
        assertThat(status(v11)).isEqualTo("SUPERSEDED");
        assertThat(status(v12)).isEqualTo("ACTIVE");
        assertThat((String) read(call(get("/api/admin/ai/categories/" + CAMBRIDGE + "/knowledge/C01-S01-K001"), 200),
                "$.unit.conceptTitle")).isEqualTo("Prepare a wet mount");

        call(post("/api/admin/ai/packages/" + v11 + "/activate"), 200);
        assertThat(status(v11)).isEqualTo("ACTIVE");
        assertThat(status(v12)).isEqualTo("SUPERSEDED");
        assertThat((String) read(call(get("/api/admin/ai/categories/" + CAMBRIDGE + "/knowledge/C01-S01-K001"), 200),
                "$.unit.conceptTitle")).isEqualTo("Prepare a temporary mount");
        MockHttpServletResponse list = call(get("/api/admin/ai/packages").param("categoryId", CAMBRIDGE.toString()), 200);
        assertThat((List<String>) read(list, "$[*].version")).containsExactlyInAnyOrder("1.1", "1.2");
    }

    @Test
    void recordsAreOnlyFoundInTheirOwnCategory() throws Exception {
        upload(CAMBRIDGE, "cambridge-biology-9700", new TestPackage().zip(), 201);
        UUID other = UUID.randomUUID();
        upload(other, "local-science", new TestPackage().with(p -> {
            p.registry.put("version", "9.0");
            p.unit(0).put("concept_title", "Local science record");
        }).zip(), 201);

        MockHttpServletResponse own = call(get("/api/admin/ai/categories/" + CAMBRIDGE + "/knowledge/C01-S01-K001"), 200);
        assertThat((String) read(own, "$.unit.conceptTitle")).isEqualTo("Prepare a temporary mount");
        assertThat((String) read(own, "$.masterLine")).contains("C01-S01-LU001").contains("Prepare a temporary mount");
        assertThat((List<String>) read(own, "$.links[*].otherId")).contains("C01-S01-K002", "C02-S01-K001");
        assertThat((List<Boolean>) read(own, "$.links[?(@.kind == 'PREREQUISITE')].mandatory")).containsExactly(true);
        // the other category sees its own record under the same id, never Cambridge's
        assertThat((String) read(call(get("/api/admin/ai/categories/" + other + "/knowledge/C01-S01-K001"), 200),
                "$.unit.conceptTitle")).isEqualTo("Local science record");
        call(get("/api/admin/ai/categories/" + UUID.randomUUID() + "/knowledge/C01-S01-K001"), 404);
        call(get("/api/admin/ai/categories/" + CAMBRIDGE + "/knowledge/C99-S01-K001"), 404);
    }

    @Test
    void chaptersAndSubtopicsGoToTheLessonTreeAsTheAdmin() throws Exception {
        UUID id = UUID.fromString(read(upload(CAMBRIDGE, "cambridge-biology-9700", new TestPackage().zip(), 201), "$.summary.id"));
        FakeCatalog.answerLessons(r -> new FakeCatalog.Reply(200, "{\"created\": 5, \"retitled\": 0, \"unchanged\": 0}"));
        UUID subject = UUID.randomUUID();
        MockHttpServletResponse r = call(post("/api/admin/ai/packages/" + id + "/tree-import").contentType(MediaType.APPLICATION_JSON)
                .content("{\"parentNodeId\": \"" + subject + "\"}"), 200);
        assertThat((Integer) read(r, "$.created")).isEqualTo(5);
        FakeCatalog.Request sent = FakeCatalog.lessons().getFirst();
        assertThat(sent.path()).isEqualTo("/api/admin/lessons/categories/" + CAMBRIDGE + "/tree-import");
        assertThat(sent.authorization()).isEqualTo("Bearer " + ADMIN);
        assertThat(sent.json().path("parentNodeId").asString()).isEqualTo(subject.toString());
        List<String> ids = new java.util.ArrayList<>();
        sent.json().path("nodes").forEach(n -> ids.add(n.path("externalId").asString() + "<" + n.path("parentExternalId").asString("")));
        assertThat(ids).containsExactly("C01<", "C02<", "C01-S01<C01", "C01-S02<C01", "C02-S01<C02");

        // content-service's refusal reaches the admin with its message
        FakeCatalog.answerLessons(r2 -> new FakeCatalog.Reply(400, "{\"detail\": \"Choose a subject for the chapters.\"}"));
        MockHttpServletResponse refused = call(post("/api/admin/ai/packages/" + id + "/tree-import")
                .contentType(MediaType.APPLICATION_JSON).content("{}"), 400);
        assertThat(refused.getContentAsString()).contains("Choose a subject for the chapters.");
    }

    private void expectFailure(TestPackage p, String failingCheck) throws Exception {
        MockHttpServletResponse r = upload(CAMBRIDGE, "broken", p.zip(), 400);
        assertThat((List<String>) read(r, "$.report.checks[?(@.passed == false)].id")).as(failingCheck).contains(failingCheck);
        assertThat((Boolean) read(r, "$.report.passed")).isFalse();
    }

    private String status(UUID id) {
        return jdbc.queryForObject("SELECT status FROM knowledge_package WHERE id = ?", String.class, id);
    }

    private MockHttpServletResponse upload(UUID category, String code, byte[] zip, int expected) throws Exception {
        return call(multipart("/api/admin/ai/packages")
                .file(new MockMultipartFile("file", "handover.zip", "application/zip", zip))
                .param("categoryId", category.toString()).param("code", code).param("name", "Cambridge Biology 9700"),
                expected);
    }

    private MockHttpServletResponse call(org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder<?> request,
                                         int expected) throws Exception {
        MockHttpServletResponse r = mvc.perform(request.header("Authorization", "Bearer " + ADMIN)).andReturn().getResponse();
        assertThat(r.getStatus()).as(r.getContentAsString()).isEqualTo(expected);
        return r;
    }

    private static <T> T read(MockHttpServletResponse r, String path) throws Exception {
        return JsonPath.read(r.getContentAsString(), path);
    }

    static Map<String, Object> none() {
        return Map.of();
    }
}
