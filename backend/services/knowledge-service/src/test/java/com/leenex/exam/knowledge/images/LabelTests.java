package com.leenex.exam.knowledge.images;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.leenex.exam.knowledge.FakeCatalog;
import com.leenex.exam.knowledge.KnowledgeTestSupport;
import com.leenex.exam.knowledge.bank.CatalogClient;
import com.leenex.exam.platform.security.TestTokens;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.json.JsonMapper;

/** Labelling a diagram and sending the questions made from the labels (AI extension Phase 12). */
class LabelTests extends KnowledgeTestSupport {

    private final String admin = "Bearer " + TestTokens.admin(UUID.randomUUID());
    private final String topicId = UUID.randomUUID().toString();
    private String image;
    private String base;

    @Autowired
    CatalogClient catalog;

    private static final String CELL = """
            [{"letter": "A", "x": 0.1, "y": 0.2, "text": "nucleus"}, {"letter": "B", "x": 0.5, "y": 0.5, "text": "chloroplast"},
             {"letter": "C", "x": 0.8, "y": 0.3, "text": "cell wall"}, {"letter": "D", "x": 0.3, "y": 0.9, "text": "vacuole"}]""";

    @BeforeEach
    void setUp() throws Exception {
        resetAi();
        catalog.forgetToken();
        cleanLibrary();
        String curriculumId = JsonPath.read(send(post("/api/admin/ai/curricula"),
                "{\"board\": \"Cambridge International\", \"level\": \"IGCSE\", \"subject\": \"Biology\"}", null)
                .andReturn().getResponse().getContentAsString(), "$.id");
        java.awt.image.BufferedImage picture = new java.awt.image.BufferedImage(400, 300, java.awt.image.BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        ImageIO.write(picture, "png", png);
        image = upload(curriculumId, "Leaf cell", "IMAGE", "cell.png", png.toByteArray());
        base = "/api/admin/ai/images/" + image + "/labels";
    }

    private String upload(String curriculumId, String title, String type, String name, byte[] bytes) throws Exception {
        String details = """
                {"curriculumId": "%s", "title": "%s", "type": "%s", "source": "Own drawing", "licence": "School"}"""
                .formatted(curriculumId, title, type);
        return JsonPath.read(mvc.perform(multipart("/api/admin/ai/materials")
                        .file(new MockMultipartFile("details", "", MediaType.APPLICATION_JSON_VALUE,
                                details.getBytes(StandardCharsets.UTF_8)))
                        .file(new MockMultipartFile("file", name, "application/octet-stream", bytes))
                        .header("Authorization", admin))
                .andReturn().getResponse().getContentAsString(), "$.id");
    }

    private ResultActions send(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request, String body,
                               String ifMatch) throws Exception {
        request.header("Authorization", admin);
        if (ifMatch != null) {
            request.header("If-Match", ifMatch);
        }
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(body);
        }
        return mvc.perform(request);
    }

    @Test
    void labelsAreSavedAsRevisionsAndOnlyAnApprovedRevisionMakesQuestions() throws Exception {
        send(get(base), null, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.revision").value(0))
                .andExpect(jsonPath("$.width").value(400))
                .andExpect(jsonPath("$.altText").value("Diagram: Leaf cell, with parts labelled by letters"))
                .andExpect(jsonPath("$.questionBlocker").value("Name at least 4 labelled parts to make questions (0 named)."));

        send(put(base), "{\"markers\": " + CELL + ", \"note\": \"first go\"}", "0").andExpect(status().isOk())
                .andExpect(jsonPath("$.revision").value(1)).andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.questionBlocker").doesNotExist());
        // someone else's first save already won
        send(put(base), "{\"markers\": []}", "0").andExpect(status().isConflict());
        String five = CELL.replace("]", ", {\"letter\": \"E\", \"x\": 0.6, \"y\": 0.6, \"text\": \"cytoplasm\"}]");
        send(put(base), "{\"markers\": " + five + "}", "1").andExpect(status().isOk())
                .andExpect(jsonPath("$.revision").value(2))
                .andExpect(jsonPath("$.revisions.length()").value(2))
                .andExpect(jsonPath("$.revisions[1].note").value("first go"));
        // bad labels and a description that gives the answer away are refused
        send(put(base), "{\"markers\": [{\"letter\": \"A\", \"x\": 1.5, \"y\": 0.1}]}", "2").andExpect(status().isBadRequest());
        send(put(base), "{\"markers\": " + CELL + ", \"altText\": \"A leaf cell with its chloroplast\"}", "2")
                .andExpect(status().isBadRequest());

        byte[] png = send(get(base + "/2/picture.png").param("names", "true"), null, null).andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.IMAGE_PNG)).andReturn().getResponse().getContentAsByteArray();
        assertThat(ImageIO.read(new java.io.ByteArrayInputStream(png)).getWidth()).isEqualTo(400);
        send(get(base + "/2/questions"), null, null).andExpect(jsonPath("$.length()").value(10))
                .andExpect(jsonPath("$[0].question").value("In the diagram, which letter shows the nucleus?"));

        String to = "{\"topicId\": \"" + topicId + "\", \"bank\": \"TRIAL\"}";
        send(post(base + "/1/send"), to, null).andExpect(status().isConflict());
        send(post(base + "/approve"), "{\"revision\": 1}", "2").andExpect(status().isOk())
                .andExpect(jsonPath("$.approvedRevision").value(1));
        send(post(base + "/2/send"), to, null).andExpect(status().isConflict());

        send(post(base + "/1/send"), to, null).andExpect(status().isOk())
                .andExpect(jsonPath("$.sent").value(8)).andExpect(jsonPath("$.already").value(0));
        List<FakeCatalog.Request> drafts = FakeCatalog.drafts();
        assertThat(drafts).hasSize(8);
        var first = drafts.getFirst().json();
        assertThat(first.path("answerSource").asString()).isEqualTo("ADMIN");
        assertThat(first.path("writerPrompt").asString()).isEqualTo("label-questions-v1");
        assertThat(first.path("bank").asString()).isEqualTo("TRIAL");
        assertThat(first.path("topicId").asString()).isEqualTo(topicId);
        assertThat(first.path("image").path("revision").asInt()).isEqualTo(1);
        assertThat(first.path("image").path("alt").asString()).doesNotContain("nucleus");
        byte[] sentPicture = Base64.getDecoder().decode(first.path("image").path("base64").asString());
        assertThat(ImageIO.read(new java.io.ByteArrayInputStream(sentPicture))).isNotNull();
        assertThat(first.path("evidence").path(0).path("title").asString()).isEqualTo("Leaf cell");

        // Sending again makes nothing new: the question bank already has every one.
        FakeCatalog.answerDrafts(r -> new FakeCatalog.Reply(200, JsonMapper.shared().writeValueAsString(Map.of(
                "questionId", UUID.randomUUID().toString(), "bank", "TRIAL", "status", "DRAFT", "created", false))));
        send(post(base + "/1/send"), "{\"topicId\": \"" + topicId + "\", \"bank\": \"TRIAL\", \"kinds\": [\"WHAT_PART\"]}", null)
                .andExpect(jsonPath("$.sent").value(0)).andExpect(jsonPath("$.already").value(4));
        // the ids are the same as the first time
        assertThat(FakeCatalog.drafts().get(8).json().path("generatedQuestionId").asString())
                .isEqualTo(drafts.get(1).json().path("generatedQuestionId").asString());
    }

    @Test
    void onlyImagesCanBeLabelledAndOnlyByAdministrators() throws Exception {
        String curriculumId = jdbc.queryForObject("SELECT curriculum_id::text FROM material WHERE id = ?::uuid", String.class, image);
        String book = upload(curriculumId, "Coursebook", "TEXTBOOK", "book.pdf",
                com.leenex.exam.knowledge.documents.TestFiles.pdf(List.of(List.of("Text.")), List.of()));
        send(get("/api/admin/ai/images/" + book + "/labels"), null, null).andExpect(status().isConflict());
        mvc.perform(get(base).header("Authorization", "Bearer " + TestTokens.student(UUID.randomUUID())))
                .andExpect(status().isForbidden());
    }
}
