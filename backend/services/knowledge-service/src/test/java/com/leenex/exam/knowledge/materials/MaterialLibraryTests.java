package com.leenex.exam.knowledge.materials;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.leenex.exam.knowledge.KnowledgeTestSupport;
import com.leenex.exam.platform.security.TestTokens;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;

/** The material library (AI extension Phase 3): curricula, uploads, file checks, versions, archive, download. */
class MaterialLibraryTests extends KnowledgeTestSupport {

    private final String admin = "Bearer " + TestTokens.admin(UUID.randomUUID());
    private String curriculumId;

    @BeforeEach
    void cleanLibrary() throws Exception {
        jdbc.update("DELETE FROM material_version");
        jdbc.update("DELETE FROM paper_extraction");
        jdbc.update("DELETE FROM knowledge_node");
        jdbc.update("DELETE FROM material");
        jdbc.update("DELETE FROM curriculum");
        curriculumId = createCurriculum("Cambridge International", "AS & A Level", "Biology", "9700");
    }

    // ---- file helpers: small but real files of each kind ----

    /** A unique, minimal PDF (the marker makes every call a different file). */
    private static byte[] pdf(String marker) {
        return ("%PDF-1.4\n% " + marker + "\n1 0 obj << /Type /Catalog >> endobj\ntrailer << /Root 1 0 R >>\n%%EOF\n")
                .getBytes(StandardCharsets.US_ASCII);
    }

    private static byte[] png() {
        byte[] b = new byte[64];
        byte[] sig = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
        System.arraycopy(sig, 0, b, 0, sig.length);
        return b;
    }

    private static byte[] zip(String... entries) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            for (String e : entries) {
                zip.putNextEntry(new ZipEntry(e));
                zip.write("<x/>".getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return out.toByteArray();
    }

    private static String details(String curriculumId, String title, String type) {
        return """
                {"curriculumId": "%s", "title": "%s", "type": "%s", "author": "D. Hayward", "edition": "3rd",
                 "publicationYear": 2020, "source": "Bought from the publisher", "licence": "Licensed for the school"}"""
                .formatted(curriculumId, title, type);
    }

    private ResultActions upload(String detailsJson, String filename, byte[] content) throws Exception {
        MockMultipartHttpServletRequestBuilder request = multipart("/api/admin/ai/materials");
        request.file(new MockMultipartFile("details", "", MediaType.APPLICATION_JSON_VALUE,
                detailsJson.getBytes(StandardCharsets.UTF_8)));
        request.file(new MockMultipartFile("file", filename, "application/octet-stream", content));
        return mvc.perform(request.header("Authorization", admin));
    }

    private String createCurriculum(String board, String level, String subject, String code) throws Exception {
        String body = mvc.perform(post("/api/admin/ai/curricula").header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"board": "%s", "level": "%s", "subject": "%s", "subjectCode": "%s"}"""
                                .formatted(board, level, subject, code)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.id");
    }

    private String idOf(ResultActions result) throws Exception {
        return JsonPath.read(result.andReturn().getResponse().getContentAsString(), "$.id");
    }

    // ---- curricula ----

    @Test
    void curriculaAreConfiguredAndCantBeDuplicated() throws Exception {
        mvc.perform(post("/api/admin/ai/curricula").header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"board\": \"  cambridge international\", \"level\": \"as & a level \", "
                                + "\"subject\": \"BIOLOGY\", \"subjectCode\": \"9700\"}"))
                .andExpect(status().isConflict());
        String igcse = createCurriculum("Cambridge International", "IGCSE", "Biology", "0610");

        mvc.perform(get("/api/admin/ai/curricula").header("Authorization", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].level").value("AS & A Level"))
                .andExpect(jsonPath("$[1].subjectLabel").value("Biology (0610)"));

        mvc.perform(put("/api/admin/ai/curricula/{id}", igcse).header("Authorization", admin).header("If-Match", "0")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"board\": \"Cambridge International\", \"level\": \"IGCSE\", \"subject\": \"Chemistry\","
                                + " \"subjectCode\": \"0620\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.subject").value("Chemistry"))
                .andExpect(jsonPath("$.version").value(1));
        mvc.perform(put("/api/admin/ai/curricula/{id}", igcse).header("Authorization", admin).header("If-Match", "0")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"board\": \"Edexcel\", \"level\": \"IGCSE\", \"subject\": \"Physics\"}"))
                .andExpect(status().isConflict());

        mvc.perform(post("/api/admin/ai/curricula/{id}/archive", igcse).header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"archived\": true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ARCHIVED"));
        mvc.perform(get("/api/admin/ai/curricula").header("Authorization", admin))
                .andExpect(jsonPath("$", hasSize(1)));
        mvc.perform(get("/api/admin/ai/curricula").param("includeArchived", "true").header("Authorization", admin))
                .andExpect(jsonPath("$", hasSize(2)));
    }

    // ---- uploads ----

    @Test
    void aTextbookIsUploadedAsVersionOneAndIsNotApprovedByUploading() throws Exception {
        byte[] file = pdf("textbook");
        String id = idOf(upload(details(curriculumId, "Biology Coursebook", "TEXTBOOK"), "C:\\books\\bio.pdf", file)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.title").value("Biology Coursebook"))
                .andExpect(jsonPath("$.approvalStatus").value("PENDING"))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.currentVersionNo").value(1))
                .andExpect(jsonPath("$.current.fileType").value("PDF"))
                .andExpect(jsonPath("$.current.originalFilename").value("bio.pdf"))
                .andExpect(jsonPath("$.current.sizeBytes").value(file.length))
                .andExpect(jsonPath("$.current.sha256").value(sha256(file)))
                .andExpect(jsonPath("$.current.processingStatus").value("QUEUED"))
                .andExpect(jsonPath("$.current.storageKey").doesNotExist())
                .andExpect(jsonPath("$.versions", hasSize(1))));

        mvc.perform(get("/api/admin/ai/curricula").header("Authorization", admin))
                .andExpect(jsonPath("$[0].materialCount").value(1));
        mvc.perform(get("/api/admin/ai/materials/{id}/versions/1/file", id).header("Authorization", admin))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "application/pdf"))
                .andExpect(header().string("Content-Disposition", containsString("attachment")))
                .andExpect(header().string("Cache-Control", containsString("no-store")))
                .andExpect(result -> assertThat(result.getResponse().getContentAsByteArray()).isEqualTo(file));
    }

    @Test
    void filesAreRecognisedByContentNotByName() throws Exception {
        upload(details(curriculumId, "Fake PDF", "NOTES"), "notes.pdf", "just some text".getBytes(StandardCharsets.UTF_8))
                .andExpect(status().isUnsupportedMediaType());
        upload(details(curriculumId, "A zip", "NOTES"), "notes.docx", zip("hello.txt"))
                .andExpect(status().isUnsupportedMediaType());

        upload(details(curriculumId, "Word notes", "NOTES"), "notes.bin",
                zip("[Content_Types].xml", "word/document.xml"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.current.fileType").value("DOCX"));
        upload(details(curriculumId, "Slides", "NOTES"), "slides",
                zip("[Content_Types].xml", "ppt/presentation.xml"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.current.fileType").value("PPTX"));

        upload(details(curriculumId, "Cell diagram", "IMAGE"), "cell.png", pdf("not an image"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("file"));
        upload(details(curriculumId, "Cell diagram", "IMAGE"), "cell.png", png())
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.current.fileType").value("PNG"));
    }

    @Test
    void theSameFileCantBeUploadedTwice() throws Exception {
        byte[] file = pdf("past paper 2024");
        String first = idOf(upload(details(curriculumId, "2024 Paper 1", "PAST_PAPER"), "p1.pdf", file)
                .andExpect(status().isCreated()));
        upload(details(curriculumId, "2024 Paper 1 again", "PAST_PAPER"), "copy.pdf", file)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.duplicateOf.materialId").value(first))
                .andExpect(jsonPath("$.duplicateOf.title").value("2024 Paper 1"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM material", Integer.class)).isEqualTo(1);
    }

    @Test
    void sourceAndLicenceAreRequiredAndTheCurriculumMustBeActive() throws Exception {
        String noLicence = details(curriculumId, "Notes", "NOTES").replace("\"Licensed for the school\"", "\"\"");
        upload(noLicence, "n.pdf", pdf("n1")).andExpect(status().isBadRequest());

        upload(details(UUID.randomUUID().toString(), "Notes", "NOTES"), "n.pdf", pdf("n2"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("curriculumId"));

        mvc.perform(post("/api/admin/ai/curricula/{id}/archive", curriculumId).header("Authorization", admin)
                .contentType(MediaType.APPLICATION_JSON).content("{\"archived\": true}"));
        upload(details(curriculumId, "Notes", "NOTES"), "n.pdf", pdf("n3"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].message").value(containsString("archived")));
    }

    @Test
    void aFileOverTheLimitIsRefusedAndNothingIsKept() throws Exception {
        byte[] big = Arrays.copyOf(pdf("big"), 1024 * 1024 + 1);
        upload(details(curriculumId, "Huge scan", "TEXTBOOK"), "huge.pdf", big)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].message").value(containsString("larger than 1 MB")));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM material", Integer.class)).isZero();
    }

    // ---- versions, edits, archive, list ----

    @Test
    void aNewFileBecomesTheCurrentVersionAndOldVersionsAreKept() throws Exception {
        byte[] v1 = pdf("edition 2");
        String id = idOf(upload(details(curriculumId, "Coursebook", "TEXTBOOK"), "v1.pdf", v1));
        jdbc.update("UPDATE material SET approval_status = 'APPROVED', approved_at = now() WHERE id = ?::uuid", id);

        byte[] v2 = pdf("edition 3");
        mvc.perform(multipart("/api/admin/ai/materials/{id}/versions", id)
                        .file(new MockMultipartFile("file", "v2.pdf", "application/pdf", v2))
                        .header("Authorization", admin))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.currentVersionNo").value(2))
                .andExpect(jsonPath("$.current.originalFilename").value("v2.pdf"))
                .andExpect(jsonPath("$.versions", hasSize(2)))
                .andExpect(jsonPath("$.versions[1].versionNo").value(1))
                .andExpect(jsonPath("$.approvalStatus").value("PENDING"));

        mvc.perform(multipart("/api/admin/ai/materials/{id}/versions", id)
                        .file(new MockMultipartFile("file", "again.pdf", "application/pdf", v1))
                        .header("Authorization", admin))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("This file is already version 1 of this material."));

        mvc.perform(get("/api/admin/ai/materials/{id}/versions/1/file", id).header("Authorization", admin))
                .andExpect(result -> assertThat(result.getResponse().getContentAsByteArray()).isEqualTo(v1));
        mvc.perform(get("/api/admin/ai/materials/{id}/versions/9/file", id).header("Authorization", admin))
                .andExpect(status().isNotFound());
    }

    @Test
    void detailsAreEditedWithTheVersionYouOpened() throws Exception {
        String id = idOf(upload(details(curriculumId, "Notes", "NOTES"), "n.pdf", pdf("edit")));
        mvc.perform(put("/api/admin/ai/materials/{id}", id).header("Authorization", admin).header("If-Match", "\"1\"")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(details(curriculumId, "Chapter 1 notes", "NOTES")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Chapter 1 notes"));
        mvc.perform(put("/api/admin/ai/materials/{id}", id).header("Authorization", admin).header("If-Match", "1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(details(curriculumId, "Stale edit", "NOTES")))
                .andExpect(status().isConflict());
        mvc.perform(put("/api/admin/ai/materials/{id}", id).header("Authorization", admin).header("If-Match", "2")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(details(curriculumId, "Chapter 1 notes", "IMAGE")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("type"));
        mvc.perform(put("/api/admin/ai/materials/{id}", id).header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(details(curriculumId, "No version", "NOTES")))
                .andExpect(status().isBadRequest());
    }

    @Test
    void archivedMaterialsTakeNoNewFilesAndCanBeRestored() throws Exception {
        String id = idOf(upload(details(curriculumId, "Old syllabus", "SYLLABUS"), "s.pdf", pdf("syllabus")));
        mvc.perform(post("/api/admin/ai/materials/{id}/archive", id).header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"archived\": true}"))
                .andExpect(jsonPath("$.status").value("ARCHIVED"));
        mvc.perform(multipart("/api/admin/ai/materials/{id}/versions", id)
                        .file(new MockMultipartFile("file", "s2.pdf", "application/pdf", pdf("syllabus 2")))
                        .header("Authorization", admin))
                .andExpect(status().isConflict());
        mvc.perform(post("/api/admin/ai/materials/{id}/archive", id).header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"archived\": false}"))
                .andExpect(jsonPath("$.status").value("ACTIVE"));
    }

    @Test
    void theListCanBeFilteredAndSearched() throws Exception {
        String chemistry = createCurriculum("Cambridge International", "AS & A Level", "Chemistry", "9701");
        upload(details(curriculumId, "Biology Coursebook", "TEXTBOOK"), "a.pdf", pdf("a"));
        upload(details(curriculumId, "2023 Paper 1", "PAST_PAPER"), "b.pdf", pdf("b"));
        String archived = idOf(upload(details(chemistry, "Chemistry 100% revision_notes", "NOTES"), "c.pdf", pdf("c")));
        mvc.perform(post("/api/admin/ai/materials/{id}/archive", archived).header("Authorization", admin)
                .contentType(MediaType.APPLICATION_JSON).content("{\"archived\": true}"));

        mvc.perform(get("/api/admin/ai/materials").header("Authorization", admin))
                .andExpect(jsonPath("$.items", hasSize(3)))
                .andExpect(jsonPath("$.page.totalElements").value(3));
        mvc.perform(get("/api/admin/ai/materials").param("curriculumId", curriculumId).header("Authorization", admin))
                .andExpect(jsonPath("$.items", hasSize(2)));
        mvc.perform(get("/api/admin/ai/materials").param("type", "PAST_PAPER").header("Authorization", admin))
                .andExpect(jsonPath("$.items", hasSize(1)))
                .andExpect(jsonPath("$.items[0].title").value("2023 Paper 1"));
        mvc.perform(get("/api/admin/ai/materials").param("status", "ACTIVE").header("Authorization", admin))
                .andExpect(jsonPath("$.items", hasSize(2)));
        mvc.perform(get("/api/admin/ai/materials").param("q", "100%").header("Authorization", admin))
                .andExpect(jsonPath("$.items", hasSize(1)));
        mvc.perform(get("/api/admin/ai/materials").param("q", "coursebook").header("Authorization", admin))
                .andExpect(jsonPath("$.items[0].title").value("Biology Coursebook"))
                .andExpect(jsonPath("$.items[0].versions", hasSize(0)));
        mvc.perform(get("/api/admin/ai/materials").param("type", "SCROLL").header("Authorization", admin))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/admin/ai/materials").param("size", "7").header("Authorization", admin))
                .andExpect(status().isBadRequest());
    }

    @Test
    void studentsCanNotUseTheLibrary() throws Exception {
        String student = "Bearer " + TestTokens.student(UUID.randomUUID());
        mvc.perform(get("/api/admin/ai/materials").header("Authorization", student)).andExpect(status().isForbidden());
        mvc.perform(multipart("/api/admin/ai/materials")
                        .file(new MockMultipartFile("file", "x.pdf", "application/pdf", pdf("student")))
                        .header("Authorization", student))
                .andExpect(status().isForbidden());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM material", Integer.class)).isZero();
    }

    private static String sha256(byte[] data) throws Exception {
        return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(data));
    }
}
