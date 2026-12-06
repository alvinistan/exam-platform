package com.leenex.exam.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.leenex.exam.content.practice.CatalogFeedPoller;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.JsonNode;

/** Learning Phase 10 (decision D3): a subtopic's links to exam topics, and keeping them current from the feed. */
class ExamPracticeTests extends ContentTestSupport {

    @Autowired
    CatalogFeedPoller poller;

    private static final UUID EXAM = UUID.randomUUID();
    private static final UUID SUBJECT = UUID.randomUUID();
    private static final UUID LENSES = UUID.randomUUID();
    private static final UUID STAINS = UUID.randomUUID();
    private static final UUID OLD_TOPIC = UUID.randomUUID();

    record Fixture(UUID categoryId, UUID chapter, UUID page) {
    }

    private Fixture fixture() throws Exception {
        UUID c = category("chapter", "subject", "chapter", "subtopic");
        UUID biology = node(c, null, "Biology");
        UUID cells = node(c, biology, "Cell structure");
        UUID microscopes = node(c, cells, "Microscopes");
        for (UUID n : List.of(biology, cells, microscopes)) {
            state(n, "PUBLISHED", 200);
        }
        exam(EXAM, c, "Biology 9700 practice", "biology-9700", "PUBLISHED", "PRACTICE", "MOCK");
        SUBJECTS.add("""
                {"id":"%s","title":"Biology","status":"ACTIVE","modules":[{"id":"%s","title":"Cells","status":"ACTIVE",
                 "topics":[{"id":"%s","title":"Microscope lenses","status":"ACTIVE"},
                           {"id":"%s","title":"Staining","status":"ACTIVE"},
                           {"id":"%s","title":"Old topic","status":"ARCHIVED"}]}]}"""
                .formatted(SUBJECT, UUID.randomUUID(), LENSES, STAINS, OLD_TOPIC));
        return new Fixture(c, cells, microscopes);
    }

    private void exam(UUID id, UUID category, String title, String slug, String status, String... modes) {
        EXAMS.put(id.toString(), """
                {"id":"%s","categoryId":"%s","title":"%s","slug":"%s","status":"%s","modes":%s,"subjectIds":["%s"]}"""
                .formatted(id, category, title, slug, status, json.writeValueAsString(List.of(modes)), SUBJECT));
    }

    private JsonNode link(UUID page, UUID exam, List<UUID> topics, int expected) throws Exception {
        return json.readTree(call(put("/api/admin/lessons/nodes/" + page + "/exam-topics"), ADMIN,
                Map.of("examId", exam.toString(), "topicIds", topics.stream().map(UUID::toString).toList()), expected)
                .getContentAsString());
    }

    private static void feed(String type, String payload, OffsetDateTime at) {
        synchronized (FEED) {
            FEED.add("""
                    {"seq":%d,"id":"%s","type":"%s","occurredAt":"%s","payload":%s}"""
                    .formatted(FEED.size() + 1, UUID.randomUUID(), type, at, payload));
        }
    }

    @Test
    void adminsLinkExamTopicsAndStudentsGetPracticeLinks() throws Exception {
        Fixture f = fixture();
        JsonNode linked = link(f.page(), EXAM, List.of(STAINS, LENSES, STAINS), 200);
        JsonNode exam = linked.get("exams").get(0);
        assertThat(exam.get("title").asString()).isEqualTo("Biology 9700 practice");
        // chosen order kept, repeats dropped
        assertThat(exam.get("topics").get(0).get("title").asString()).isEqualTo("Staining");
        assertThat(exam.get("topics")).hasSize(2);

        JsonNode practice = json.readTree(getAs("/api/lessons/subtopics/" + f.page() + "/practice", STUDENT, 200)
                .getContentAsString());
        assertThat(practice.get(0).get("slug").asString()).isEqualTo("biology-9700");
        assertThat(practice.get(0).get("practice").asBoolean()).isTrue();
        assertThat(practice.get(0).get("topics").get(1).get("topicId").asString()).isEqualTo(LENSES.toString());
        getAs("/api/lessons/subtopics/" + f.page() + "/practice", null, 401);
        getAs("/api/admin/lessons/nodes/" + f.page() + "/exam-topics", STUDENT, 403);

        // students only see published exams
        jdbc.update("UPDATE linked_exam SET status = 'DRAFT'");
        assertThat(getAs("/api/lessons/subtopics/" + f.page() + "/practice", STUDENT, 200).getContentAsString())
                .isEqualTo("[]");

        // an empty list unlinks the exam and forgets it
        link(f.page(), EXAM, List.of(), 200);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM linked_exam", Integer.class)).isZero();
        assertThat(jdbc.queryForList("SELECT action FROM audit_event WHERE action = 'LESSON_EXAM_TOPICS_LINKED'"))
                .hasSize(2);
    }

    @Test
    void linksAreCheckedWithTheCatalogue() throws Exception {
        Fixture f = fixture();
        // a topic of another exam, an archived topic
        assertThat(link(f.page(), EXAM, List.of(UUID.randomUUID()), 400).toString()).contains("isn't in this exam");
        assertThat(link(f.page(), EXAM, List.of(OLD_TOPIC), 400).toString()).contains("archived");
        // an exam of another category
        UUID other = UUID.randomUUID();
        exam(other, UUID.randomUUID(), "Nursing", "nursing", "PUBLISHED", "PRACTICE");
        assertThat(link(f.page(), other, List.of(LENSES), 400).toString()).contains("another category");
        // an unknown exam
        link(f.page(), UUID.randomUUID(), List.of(LENSES), 404);
        // only subtopics hold links
        assertThat(link(f.chapter(), EXAM, List.of(LENSES), 400).toString()).contains("subtopics");
        // the catalogue is asked with the admin's own token (the stub refuses any other)
        assertThat(jdbc.queryForObject("SELECT count(*) FROM node_exam_topic", Integer.class)).isZero();
    }

    @Test
    void theCatalogueFeedKeepsLinkedExamsCurrent() throws Exception {
        Fixture f = fixture();
        link(f.page(), EXAM, List.of(LENSES), 200);
        OffsetDateTime now = OffsetDateTime.now();
        UUID unrelated = UUID.randomUUID();
        // renamed and Practice turned off; an older event and an exam nobody links are ignored
        feed("ExamUpdated", """
                {"examId":"%s","categoryId":"%s","title":"Old title","slug":"old","status":"PUBLISHED","modes":[]}"""
                .formatted(EXAM, f.categoryId()), now.minusDays(1));
        feed("ExamUpdated", """
                {"examId":"%s","categoryId":"%s","title":"Biology (new)","slug":"biology-new","status":"PUBLISHED","modes":["MOCK"]}"""
                .formatted(EXAM, f.categoryId()), now.plusSeconds(5));
        feed("ExamPublished", """
                {"examId":"%s","categoryId":"%s","title":"Other","slug":"other","status":"PUBLISHED","modes":[]}"""
                .formatted(unrelated, f.categoryId()), now.plusSeconds(6));
        while (poller.pollOnce() > 0) {
            // drain
        }
        JsonNode practice = json.readTree(getAs("/api/lessons/subtopics/" + f.page() + "/practice", STUDENT, 200)
                .getContentAsString());
        assertThat(practice.get(0).get("title").asString()).isEqualTo("Biology (new)");
        assertThat(practice.get(0).get("slug").asString()).isEqualTo("biology-new");
        assertThat(practice.get(0).get("practice").asBoolean()).isFalse();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM linked_exam", Integer.class)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT last_seq FROM feed_cursor WHERE source = 'catalog'", Long.class))
                .isEqualTo(3L);

        // an event read twice is applied once; deleting the exam removes its links
        jdbc.update("UPDATE feed_cursor SET last_seq = 0");
        feed("ExamDeleted", """
                {"examId":"%s","categoryId":"%s"}""".formatted(EXAM, f.categoryId()), now.plusSeconds(10));
        while (poller.pollOnce() > 0) {
            // drain
        }
        assertThat(jdbc.queryForObject("SELECT count(*) FROM node_exam_topic", Integer.class)).isZero();
        assertThat(getAs("/api/lessons/subtopics/" + f.page() + "/practice", STUDENT, 200).getContentAsString())
                .isEqualTo("[]");
    }
}
