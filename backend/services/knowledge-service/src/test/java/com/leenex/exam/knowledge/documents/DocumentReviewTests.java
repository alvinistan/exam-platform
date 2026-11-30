package com.leenex.exam.knowledge.documents;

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
import com.leenex.exam.knowledge.KnowledgeTestSupport;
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

/** Reading uploaded files in the background, reviewing the structure found, and approving (AI extension Phase 4). */
class DocumentReviewTests extends KnowledgeTestSupport {

    private final String admin = "Bearer " + TestTokens.admin(UUID.randomUUID());
    private String curriculumId;

    @Autowired
    JobStore jobs;

    @Autowired
    JobRunner runner;

    private static final List<String> TEXT = List.of("Cells are the basic units of life in every organism.",
            "A membrane surrounds the cytoplasm of each cell.");

    @BeforeEach
    void clean() throws Exception {
        cleanLibrary();
        String body = mvc.perform(post("/api/admin/ai/curricula").header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"board\": \"Cambridge International\", \"level\": \"AS & A Level\","
                                + " \"subject\": \"Biology\", \"subjectCode\": \"9700\"}"))
                .andReturn().getResponse().getContentAsString();
        curriculumId = JsonPath.read(body, "$.id");
    }

    private String upload(String title, String type, String filename, byte[] content) throws Exception {
        String details = """
                {"curriculumId": "%s", "title": "%s", "type": "%s", "source": "Publisher", "licence": "School licence"}"""
                .formatted(curriculumId, title, type);
        String body = mvc.perform(multipart("/api/admin/ai/materials")
                        .file(new MockMultipartFile("details", "", MediaType.APPLICATION_JSON_VALUE,
                                details.getBytes(StandardCharsets.UTF_8)))
                        .file(new MockMultipartFile("file", filename, "application/octet-stream", content))
                        .header("Authorization", admin))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.id");
    }

    private ResultActions structure(String materialId) throws Exception {
        return mvc.perform(get("/api/admin/ai/materials/{id}/structure", materialId).header("Authorization", admin));
    }

    private Map<String, Object> section(String materialId, String title) throws Exception {
        String body = structure(materialId).andReturn().getResponse().getContentAsString();
        List<Map<String, Object>> found = JsonPath.read(body, "$.sections[?(@.title == '" + title + "')]");
        assertThat(found).as("section " + title).hasSize(1);
        return found.getFirst();
    }

    private ResultActions edit(String materialId, Map<String, Object> section, String json) throws Exception {
        return mvc.perform(put("/api/admin/ai/materials/{m}/sections/{s}", materialId, section.get("id"))
                .header("Authorization", admin).header("If-Match", String.valueOf(section.get("version")))
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private void readQueuedFiles() {
        JobsForTests.runQueued(jobs, runner);
    }

    private byte[] book() throws Exception {
        return TestFiles.pdf(List.of(TEXT, TEXT, TEXT, TEXT), List.of(
                new TestFiles.Mark(1, "Chapter 1 Cell structure", 1),
                new TestFiles.Mark(2, "1.1 Eukaryotic cells", 2),
                new TestFiles.Mark(1, "Chapter 2 Biological molecules", 4)));
    }

    @Test
    void anUploadIsQueuedReadAndItsStructureProposed() throws Exception {
        String id = upload("Coursebook", "TEXTBOOK", "book.pdf", book());
        mvc.perform(get("/api/admin/ai/materials/{id}", id).header("Authorization", admin))
                .andExpect(jsonPath("$.current.processingStatus").value("QUEUED"))
                .andExpect(jsonPath("$.current.processingRuns").value(1));
        assertThat(jdbc.queryForObject("SELECT type || '|' || idempotency_key FROM job", String.class))
                .matches("DOCUMENT_PROCESSING\\|version:[0-9a-f-]{36}:run:1");

        readQueuedFiles();

        String body = structure(id)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version.processingStatus").value("COMPLETED"))
                .andExpect(jsonPath("$.version.pageCount").value(4))
                .andExpect(jsonPath("$.version.textPageCount").value(4))
                .andExpect(jsonPath("$.version.warnings", hasSize(0)))
                .andExpect(jsonPath("$.sections", hasSize(3)))
                .andExpect(jsonPath("$.counts.proposed").value(3))
                .andExpect(jsonPath("$.approvalBlockers", hasItem("3 sections still need review.")))
                .andReturn().getResponse().getContentAsString();
        Map<String, Object> chapter1 = section(id, "Chapter 1 Cell structure");
        Map<String, Object> topic = section(id, "1.1 Eukaryotic cells");
        Map<String, Object> chapter2 = section(id, "Chapter 2 Biological molecules");
        assertThat(topic.get("parentId")).isEqualTo(chapter1.get("id"));
        assertThat(chapter2.get("parentId")).isNull();
        assertThat(List.of(chapter1.get("pageFrom"), chapter1.get("pageTo"), topic.get("pageFrom"), topic.get("pageTo"),
                chapter2.get("pageFrom"), chapter2.get("pageTo"))).containsExactly(1, 3, 2, 3, 4, 4);
        assertThat(body).contains("\"origin\":\"OUTLINE\"");

        mvc.perform(get("/api/admin/ai/materials/{id}/versions/1/pages/2", id).header("Authorization", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.text").value(containsString("basic units of life")))
                .andExpect(jsonPath("$.ocr").value(false));
        mvc.perform(get("/api/admin/ai/materials/{id}/versions/1/pages/99", id).header("Authorization", admin))
                .andExpect(status().isNotFound());
    }

    @Test
    void reviewThenApproveAndAnyLaterChangeNeedsApprovalAgain() throws Exception {
        String id = upload("Coursebook", "TEXTBOOK", "book.pdf", book());
        readQueuedFiles();

        mvc.perform(post("/api/admin/ai/materials/{id}/approve", id).header("Authorization", admin))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.blockers[0]").value("3 sections still need review."));

        Map<String, Object> topic = section(id, "1.1 Eukaryotic cells");
        edit(id, topic, """
                {"title": "1.1 Eukaryotic cells and organelles", "level": 2, "parentId": "%s", "pageFrom": 2, "pageTo": 3,
                 "reviewStatus": "APPROVED"}""".formatted(topic.get("parentId")))
                .andExpect(status().isOk());
        Map<String, Object> renamed = section(id, "1.1 Eukaryotic cells and organelles");
        assertThat(renamed.get("originalTitle")).isEqualTo("1.1 Eukaryotic cells");
        assertThat(renamed.get("reviewStatus")).isEqualTo("APPROVED");
        edit(id, topic, "{\"title\": \"Stale\", \"level\": 2, \"reviewStatus\": \"APPROVED\"}")
                .andExpect(status().isConflict());

        Map<String, Object> chapter2 = section(id, "Chapter 2 Biological molecules");
        edit(id, chapter2, "{\"title\": \"Chapter 2 Biological molecules\", \"level\": 1, \"pageFrom\": 4, \"pageTo\": 4,"
                + " \"reviewStatus\": \"REJECTED\"}").andExpect(status().isOk());
        mvc.perform(post("/api/admin/ai/materials/{id}/sections/approve-proposed", id).header("Authorization", admin))
                .andExpect(jsonPath("$.counts.approved").value(2))
                .andExpect(jsonPath("$.counts.rejected").value(1))
                .andExpect(jsonPath("$.approvalBlockers", hasSize(0)));

        mvc.perform(post("/api/admin/ai/materials/{id}/approve", id).header("Authorization", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.approvalStatus").value("APPROVED"))
                .andExpect(jsonPath("$.approvedAt").isNotEmpty());

        Map<String, Object> chapter1 = section(id, "Chapter 1 Cell structure");
        edit(id, chapter1, "{\"title\": \"Chapter 1 Cells\", \"level\": 1, \"pageFrom\": 1, \"pageTo\": 3,"
                + " \"reviewStatus\": \"APPROVED\"}").andExpect(status().isOk());
        mvc.perform(get("/api/admin/ai/materials/{id}", id).header("Authorization", admin))
                .andExpect(jsonPath("$.approvalStatus").value("PENDING"))
                .andExpect(jsonPath("$.approvedAt").isEmpty());
    }

    @Test
    void duplicatesAreMergedAndMissingSectionsAdded() throws Exception {
        byte[] pdf = TestFiles.pdf(List.of(TEXT, TEXT, TEXT), List.of(
                new TestFiles.Mark(1, "Cell structure", 1),
                new TestFiles.Mark(1, "Cell structure (continued)", 2),
                new TestFiles.Mark(2, "Organelles", 3)));
        String id = upload("Notes", "NOTES", "notes.pdf", pdf);
        readQueuedFiles();

        Map<String, Object> first = section(id, "Cell structure");
        Map<String, Object> second = section(id, "Cell structure (continued)");
        Map<String, Object> organelles = section(id, "Organelles");
        assertThat(organelles.get("parentId")).isEqualTo(second.get("id"));

        mvc.perform(post("/api/admin/ai/materials/{id}/sections/merge", id).header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetId\": \"%s\", \"sourceIds\": [\"%s\"]}".formatted(organelles.get("id"), second.get("id"))))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/admin/ai/materials/{id}/sections/merge", id).header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetId\": \"%s\", \"sourceIds\": [\"%s\"]}".formatted(first.get("id"), second.get("id"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.counts.merged").value(1));
        assertThat(section(id, "Organelles").get("parentId")).isEqualTo(first.get("id"));
        assertThat(section(id, "Cell structure").get("pageTo")).isEqualTo(3);
        assertThat(section(id, "Cell structure (continued)").get("mergedInto")).isEqualTo(first.get("id"));

        mvc.perform(post("/api/admin/ai/materials/{id}/sections", id).header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"section": {"title": "Cell membranes", "level": 2, "parentId": "%s", "pageFrom": 3,
                                 "reviewStatus": "APPROVED"}, "afterSectionId": "%s"}"""
                                .formatted(first.get("id"), organelles.get("id"))))
                .andExpect(status().isCreated());
        Map<String, Object> added = section(id, "Cell membranes");
        assertThat(added.get("origin")).isEqualTo("MANUAL");
        assertThat(added.get("reviewStatus")).isEqualTo("APPROVED");

        mvc.perform(post("/api/admin/ai/materials/{id}/sections", id).header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"section\": {\"title\": \"Wrong\", \"level\": 1, \"parentId\": \"%s\", \"reviewStatus\": \"APPROVED\"}}"
                                .formatted(first.get("id"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("parentId"));
        mvc.perform(post("/api/admin/ai/materials/{id}/sections", id).header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"section\": {\"title\": \"Far away\", \"level\": 2, \"pageFrom\": 40, \"reviewStatus\": \"APPROVED\"}}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("pageFrom"));
    }

    @Test
    void aDamagedFileFailsWithAReasonAndCanBeReadAgain() throws Exception {
        String id = upload("Broken scan", "PAST_PAPER", "broken.pdf", "%PDF-1.4 this is not a real pdf".getBytes());
        readQueuedFiles();
        structure(id)
                .andExpect(jsonPath("$.version.processingStatus").value("FAILED"))
                .andExpect(jsonPath("$.version.processingError").value(containsString("couldn't be read")))
                .andExpect(jsonPath("$.approvalBlockers[0]").value(containsString("Reading the file failed")));

        mvc.perform(post("/api/admin/ai/materials/{id}/reprocess", id).header("Authorization", admin))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.idempotencyKey").value(containsString(":run:2")));
        mvc.perform(post("/api/admin/ai/materials/{id}/reprocess", id).header("Authorization", admin))
                .andExpect(status().isConflict());
    }

    @Test
    void cancellingAWaitingReadingLeavesAClearStatus() throws Exception {
        String id = upload("Coursebook", "TEXTBOOK", "book.pdf", book());
        String jobId = jdbc.queryForObject("SELECT id::text FROM job", String.class);
        mvc.perform(post("/api/admin/ai/jobs/{id}/cancel", jobId).header("Authorization", admin))
                .andExpect(jsonPath("$.status").value("CANCELLED"));
        structure(id)
                .andExpect(jsonPath("$.version.processingStatus").value("FAILED"))
                .andExpect(jsonPath("$.version.processingError").value("Reading was cancelled."));

        mvc.perform(post("/api/admin/ai/materials/{id}/reprocess", id).header("Authorization", admin))
                .andExpect(status().isAccepted());
        readQueuedFiles();
        structure(id).andExpect(jsonPath("$.version.processingStatus").value("COMPLETED"));
    }

    @Test
    void aNewFileVersionIsReadAndOnlyTheCurrentStructureCanChange() throws Exception {
        String id = upload("Coursebook", "TEXTBOOK", "book.pdf", book());
        readQueuedFiles();
        Map<String, Object> oldChapter = section(id, "Chapter 1 Cell structure");

        byte[] v2 = TestFiles.pdf(List.of(TEXT, TEXT), List.of(new TestFiles.Mark(1, "Chapter 1 Cells (3rd edition)", 1),
                new TestFiles.Mark(1, "Chapter 2 Molecules", 2)));
        mvc.perform(multipart("/api/admin/ai/materials/{id}/versions", id)
                        .file(new MockMultipartFile("file", "v2.pdf", "application/pdf", v2))
                        .header("Authorization", admin))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.current.processingStatus").value("QUEUED"));
        readQueuedFiles();
        structure(id).andExpect(jsonPath("$.sections[0].title").value("Chapter 1 Cells (3rd edition)"));
        mvc.perform(get("/api/admin/ai/materials/{id}/structure", id).param("versionNo", "1").header("Authorization", admin))
                .andExpect(jsonPath("$.sections", hasSize(3)));

        edit(id, oldChapter, "{\"title\": \"Old\", \"level\": 1, \"reviewStatus\": \"APPROVED\"}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.detail").value("Only the current file's structure can be changed."));
    }

    @Test
    void aMaterialWithoutSectionsCanBeApprovedOnceReadAndRejectingNeedsAReason() throws Exception {
        String id = upload("Mark scheme 2024", "MARK_SCHEME", "ms.pdf", TestFiles.pdf(List.of(TEXT), List.of()));
        readQueuedFiles();
        structure(id).andExpect(jsonPath("$.sections", hasSize(0)))
                .andExpect(jsonPath("$.version.warnings[0]").value(containsString("No chapters or topics were found")))
                .andExpect(jsonPath("$.approvalBlockers", hasSize(0)));

        mvc.perform(post("/api/admin/ai/materials/{id}/reject", id).header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"note\": \"\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/admin/ai/materials/{id}/reject", id).header("Authorization", admin)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"note\": \"Wrong year's mark scheme\"}"))
                .andExpect(jsonPath("$.approvalStatus").value("REJECTED"))
                .andExpect(jsonPath("$.reviewNote").value("Wrong year's mark scheme"));
        mvc.perform(post("/api/admin/ai/materials/{id}/approve", id).header("Authorization", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.approvalStatus").value("APPROVED"))
                .andExpect(jsonPath("$.reviewNote").isEmpty());
    }

    @Test
    void anImageIsReadAsOnePage() throws Exception {
        byte[] png = new byte[64];
        System.arraycopy(new byte[] {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A}, 0, png, 0, 8);
        String id = upload("Cell diagram", "IMAGE", "cell.png", png);
        readQueuedFiles();
        structure(id)
                .andExpect(jsonPath("$.version.processingStatus").value("COMPLETED"))
                .andExpect(jsonPath("$.version.pageCount").value(1))
                .andExpect(jsonPath("$.version.warnings[0]").value(containsString("OCR is turned off")));
    }
    @Test
    void partsThatArentTeachingTextAreLeftOutWithAReasonAndCanStillBeApproved() throws Exception {
        byte[] pdf = TestFiles.pdf(List.of(TEXT, TEXT, TEXT, TEXT, TEXT), List.of(
                new TestFiles.Mark(1, "Preface", 1),
                new TestFiles.Mark(2, "About this book", 1),
                new TestFiles.Mark(1, "Chapter 1 Cell structure", 2),
                new TestFiles.Mark(2, "1.1 Eukaryotic cells", 2),
                new TestFiles.Mark(2, "Key Terms", 3),
                new TestFiles.Mark(2, "Review Questions", 4),
                new TestFiles.Mark(1, "Index", 5)));
        String id = upload("Coursebook", "TEXTBOOK", "book.pdf", pdf);
        readQueuedFiles();

        structure(id).andExpect(jsonPath("$.counts.proposed").value(2))
                .andExpect(jsonPath("$.counts.rejected").value(5));
        assertThat(section(id, "Preface").get("skipReason")).isEqualTo("FRONT_BACK_MATTER");
        assertThat(section(id, "About this book").get("skipReason")).isEqualTo("FRONT_BACK_MATTER");
        assertThat(section(id, "Index").get("skipReason")).isEqualTo("FRONT_BACK_MATTER");
        assertThat(section(id, "Key Terms").get("skipReason")).isEqualTo("CHAPTER_EXTRAS");
        assertThat(section(id, "Review Questions").get("reviewStatus")).isEqualTo("REJECTED");
        assertThat(section(id, "1.1 Eukaryotic cells").get("skipReason")).isNull();

        mvc.perform(post("/api/admin/ai/materials/{id}/sections/approve-proposed", id).header("Authorization", admin))
                .andExpect(jsonPath("$.counts.approved").value(2))
                .andExpect(jsonPath("$.counts.rejected").value(5));

        // an admin can still use one: approving it clears the reason
        Map<String, Object> terms = section(id, "Key Terms");
        edit(id, terms, """
                {"title": "Key Terms", "level": 2, "parentId": "%s", "pageFrom": 3, "pageTo": 3, "reviewStatus": "APPROVED"}"""
                .formatted(terms.get("parentId"))).andExpect(status().isOk());
        assertThat(section(id, "Key Terms").get("reviewStatus")).isEqualTo("APPROVED");
        assertThat(section(id, "Key Terms").get("skipReason")).isNull();
    }
}
