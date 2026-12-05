package com.leenex.exam.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.nio.file.Files;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;

/** Deleting a category with everything in it, only when no student used it (owner's decision, 30 Nov). */
class CategoryDeletionTests extends CatalogTestSupport {

    @BeforeEach
    void freshStub() {
        OTHERS.reset();
    }

    @Test
    void anUnusedCategoryIsDeletedWithEverythingInItButSharedSubjectsStay() throws Exception {
        UUID category = createCategory();
        String name = jdbc.queryForObject("SELECT name FROM catalog.exam_category WHERE id = ?", String.class, category);
        Content own = createContent();
        Content shared = createContent();
        UUID first = createExam(category, unique("del-a"), List.of(own.subjectId()));
        UUID second = createExam(category, unique("del-b"), List.of(shared.subjectId()));
        UUID elsewhere = createExam(createCategory(), unique("keep"), List.of(shared.subjectId()));
        expect(adminPost("/api/admin/catalog/exams/" + second + "/archive", null), 200);

        String key = read(expect(mvc.perform(multipart("/api/admin/catalog/media")
                        .file(new MockMultipartFile("file", "cell.png", "image/png", MediaTests.image("png", 20, 20)))
                        .header("Authorization", "Bearer " + ADMIN)).andReturn().getResponse(), 201), "$.key");
        Map<String, Object> withPicture = questionInput(own.topicId(), "MAIN", "Which part is labelled X?");
        withPicture.put("stemMediaKey", key);
        withPicture.put("stemMediaAlt", "A cell with one part labelled X");
        UUID pictured = UUID.fromString(read(expect(adminPost("/api/admin/catalog/questions", withPicture), 201), "$.id"));
        expect(transition(pictured, "REVIEWED"), 200);
        expect(transition(pictured, "PUBLISHED"), 200); // frozen: only a category deletion may remove it
        publishedQuestion(own.topicId(), "TRIAL", "A free public question");
        UUID kept = publishedQuestion(shared.topicId(), "MAIN", "A question another exam still uses");
        OTHERS.lessons = "{\"nodes\": 5, \"publishedNodes\": 0}"; // an unpublished lesson tree goes with the category
        assertThat(Files.exists(MEDIA_DIR.resolve(key))).isTrue();

        MockHttpServletResponse preview = expect(adminGet("/api/admin/catalog/categories/" + category + "/deletion"), 200);
        assertThat((List<String>) read(preview, "$.exams[*].id")).containsExactlyInAnyOrder(first.toString(), second.toString());
        assertThat((Integer) read(preview, "$.subjects")).isEqualTo(1);
        assertThat((Integer) read(preview, "$.topics")).isEqualTo(1);
        assertThat((Integer) read(preview, "$.questions")).isEqualTo(2);
        assertThat((Integer) read(preview, "$.pictures")).isEqualTo(1);
        assertThat((List<String>) read(preview, "$.keptSubjects")).singleElement().asString().contains("also used by");
        assertThat((Integer) read(preview, "$.library.curricula")).isEqualTo(2);
        assertThat((Integer) read(preview, "$.lessons.nodes")).isEqualTo(5);
        assertThat((List<?>) read(preview, "$.blockers")).isEmpty();
        assertThat(OTHERS.requests).allSatisfy(r -> assertThat(r.authorization()).isEqualTo("Bearer " + ADMIN));
        assertThat(OTHERS.requests).noneMatch(r -> r.path().endsWith("/detach") || r.path().endsWith("/purge"));

        expect(adminPost("/api/admin/catalog/categories/" + category + "/delete", Map.of("name", "Something else")), 400);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog.exam WHERE category_id = ?", Integer.class, category))
                .isEqualTo(2);

        MockHttpServletResponse done = expect(adminPost("/api/admin/catalog/categories/" + category + "/delete",
                Map.of("name", name)), 200);
        assertThat((Integer) read(done, "$.exams")).isEqualTo(2);
        assertThat((Integer) read(done, "$.questions")).isEqualTo(2);
        assertThat((Integer) read(done, "$.curriculaMoved")).isEqualTo(2);
        assertThat((Integer) read(done, "$.lessonItemsRemoved")).isEqualTo(5);
        assertThat(OTHERS.requests).anyMatch(r -> r.method().equals("POST")
                && r.path().equals("/api/admin/lessons/categories/" + category + "/purge"));
        assertThat(OTHERS.requests).anyMatch(r -> r.method().equals("POST")
                && r.path().equals("/api/admin/ai/categories/" + category + "/detach"));

        assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog.exam_category WHERE id = ?", Integer.class, category)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog.exam WHERE id IN (?, ?)", Integer.class, first, second)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog.subject WHERE id = ?", Integer.class, own.subjectId())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog.topic WHERE id = ?", Integer.class, own.topicId())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM bank_main.question WHERE id = ?", Integer.class, pictured)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM bank_trial.question q JOIN catalog.topic t ON t.id = q.topic_id "
                + "WHERE t.module_id = ?", Integer.class, own.moduleId())).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog.media_object WHERE key = ?", Integer.class, key)).isZero();
        assertThat(Files.exists(MEDIA_DIR.resolve(key))).isFalse();
        // the shared subject, its question and the other exam stay
        assertThat(jdbc.queryForObject("SELECT count(*) FROM bank_main.question WHERE id = ?", Integer.class, kept)).isOne();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog.exam WHERE id = ?", Integer.class, elsewhere)).isOne();
        // other services hear about it; the admin action is in the audit trail
        assertThat(jdbc.queryForList("SELECT event_type FROM catalog.outbox_event WHERE aggregate_id IN (?, ?, ?)",
                String.class, first.toString(), second.toString(), category.toString()))
                .contains("ExamDeleted", "CategoryDeleted").filteredOn("ExamDeleted"::equals).hasSize(2);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog.audit_event WHERE action = 'CATEGORY_DELETED' "
                + "AND target_id = ?", Integer.class, category.toString())).isOne();
        // frozen questions stay frozen for everything else
        assertThat(jdbc.queryForObject("SELECT current_setting('catalog.purging', true)", String.class)).isNotEqualTo("on");
        expect(adminGet("/api/admin/catalog/categories/" + category + "/deletion"), 404);
    }

    @Test
    void publishedUsedOrSoldExamsStopTheDeletionAndNothingIsDeleted() throws Exception {
        UUID category = createCategory();
        String name = jdbc.queryForObject("SELECT name FROM catalog.exam_category WHERE id = ?", String.class, category);
        UUID exam = publishedExam(category, unique("used"));
        OTHERS.attempts = "[{\"examId\": \"" + exam + "\", \"students\": 3, \"attempts\": 7}]";
        OTHERS.billing = "{\"exams\": [{\"examId\": \"" + exam + "\", \"students\": 4}],"
                + " \"sold\": [{\"kind\": \"PLAN\", \"id\": \"" + UUID.randomUUID() + "\", \"name\": \"Biology for a month\"}]}";

        MockHttpServletResponse preview = expect(adminGet("/api/admin/catalog/categories/" + category + "/deletion"), 200);
        assertThat((Integer) read(preview, "$.exams[0].attempts")).isEqualTo(7);
        assertThat((Integer) read(preview, "$.exams[0].students")).isEqualTo(4);
        assertThat((List<String>) read(preview, "$.blockers")).hasSize(3)
                .anyMatch(b -> b.contains("is published")).anyMatch(b -> b.contains("7 attempts, 4 students"))
                .anyMatch(b -> b.contains("Biology for a month"));

        MockHttpServletResponse refused = expect(adminPost("/api/admin/catalog/categories/" + category + "/delete",
                Map.of("name", name)), 409);
        assertThat((List<String>) read(refused, "$.blockers")).hasSize(3);
        assertThat(OTHERS.requests).noneMatch(r -> r.path().endsWith("/detach"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog.exam WHERE id = ?", Integer.class, exam)).isOne();
    }

    @Test
    void publishedLessonsStopTheDeletion() throws Exception {
        UUID category = createCategory();
        String name = jdbc.queryForObject("SELECT name FROM catalog.exam_category WHERE id = ?", String.class, category);
        OTHERS.lessons = "{\"nodes\": 4, \"publishedNodes\": 2}";
        MockHttpServletResponse preview = expect(adminGet("/api/admin/catalog/categories/" + category + "/deletion"), 200);
        assertThat((List<String>) read(preview, "$.blockers")).singleElement().asString()
                .contains("2 published lesson items");
        expect(adminPost("/api/admin/catalog/categories/" + category + "/delete", Map.of("name", name)), 409);
        assertThat(OTHERS.requests).noneMatch(r -> r.path().endsWith("/purge") || r.path().endsWith("/detach"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog.exam_category WHERE id = ?", Integer.class, category))
                .isOne();
    }

    @Test
    void whenAnotherServiceCantBeAskedNothingIsDeleted() throws Exception {
        UUID category = createCategory();
        String name = jdbc.queryForObject("SELECT name FROM catalog.exam_category WHERE id = ?", String.class, category);
        createExam(category, unique("lonely"), List.of(createContent().subjectId()));
        OTHERS.failing = true;
        expect(adminGet("/api/admin/catalog/categories/" + category + "/deletion"), 503);
        expect(adminPost("/api/admin/catalog/categories/" + category + "/delete", Map.of("name", name)), 503);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM catalog.exam_category WHERE id = ?", Integer.class, category)).isOne();
    }

    @Test
    void onlyAdminsMayDeleteACategory() throws Exception {
        UUID category = createCategory();
        expect(call(get("/api/admin/catalog/categories/" + category + "/deletion"), STUDENT, null), 403);
        expect(call(post("/api/admin/catalog/categories/" + category + "/delete"), STUDENT, Map.of("name", "x")), 403);
        assertThat(OTHERS.requests).isEmpty();
    }
}
