package com.leenex.exam.content.practice;

import com.leenex.exam.content.lessons.LessonCatalogService;
import com.leenex.exam.content.support.AuditLog;
import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Exam Practice (Learning Phase 10, decision D3): a subtopic links to topics of exams in the same catalogue category,
 * and students get a "practise these" link to the exam with those topics chosen. The exam and topic titles are copied
 * when linked and the exam is kept current from catalog-service's feed ({@link CatalogFeedPoller}).
 */
@Service
public class ExamLinkService {

    public record LinkedTopic(UUID topicId, String title) {
    }

    /** An exam a subtopic links to, with the linked topics in the order chosen. */
    public record LinkedExam(UUID examId, String title, String slug, String status, List<String> modes,
                             List<LinkedTopic> topics) {
    }

    public record NodeLinks(UUID nodeId, UUID categoryId, List<LinkedExam> exams) {
    }

    /**
     * What students see: published exams only.
     *
     * @param practice whether the exam offers Practice mode (else the link goes to the exam's page)
     */
    public record PracticeExam(UUID examId, String title, String slug, boolean practice, List<LinkedTopic> topics) {
    }

    static final int MAX_TOPICS_PER_EXAM = 50;
    static final int MAX_EXAMS_PER_NODE = 10;

    private final JdbcClient jdbc;
    private final CatalogClient catalog;
    private final LessonCatalogService lessons;
    private final AuditLog audit;

    public ExamLinkService(JdbcClient jdbc, CatalogClient catalog, LessonCatalogService lessons, AuditLog audit) {
        this.jdbc = jdbc;
        this.catalog = catalog;
        this.lessons = lessons;
        this.audit = audit;
    }

    public NodeLinks forNode(UUID nodeId) {
        UUID categoryId = subtopicCategory(nodeId);
        return new NodeLinks(nodeId, categoryId, links(nodeId, false));
    }

    /**
     * Replaces the subtopic's links to one exam with {@code topicIds}, in that order; an empty list removes the exam.
     * The exam must be in the subtopic's catalogue category and each topic in one of its subjects (not archived).
     */
    @Transactional
    public NodeLinks link(UUID nodeId, UUID examId, List<UUID> topicIds, String bearer, UUID actor) {
        UUID categoryId = subtopicCategory(nodeId);
        List<UUID> wanted = new ArrayList<>(new LinkedHashSet<>(topicIds));
        if (wanted.size() > MAX_TOPICS_PER_EXAM) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "Link at most " + MAX_TOPICS_PER_EXAM
                    + " topics of one exam.");
        }
        jdbc.sql("SELECT id FROM learning_node WHERE id = :n FOR UPDATE").param("n", nodeId).query(UUID.class).single();
        if (wanted.isEmpty()) {
            int removed = jdbc.sql("DELETE FROM node_exam_topic WHERE node_id = :n AND exam_id = :e").param("n", nodeId)
                    .param("e", examId).update();
            dropUnused(examId);
            if (removed > 0) {
                audit.record(actor, "LESSON_EXAM_TOPICS_LINKED", "LEARNING_NODE", nodeId,
                        Map.of("examId", examId.toString(), "topics", 0));
            }
            return forNode(nodeId);
        }
        CatalogClient.Exam exam = catalog.exam(bearer, examId);
        if (!exam.categoryId().equals(categoryId)) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED,
                    "That exam is in another category; link exams of this subtopic's category only.");
        }
        Map<UUID, CatalogClient.Topic> topics = new LinkedHashMap<>();
        catalog.topics(bearer, exam.subjectIds()).forEach(t -> topics.put(t.id(), t));
        for (UUID id : wanted) {
            CatalogClient.Topic t = topics.get(id);
            if (t == null) {
                throw new ApiException(ProblemCode.VALIDATION_FAILED, "A topic you chose isn't in this exam.");
            }
            if ("ARCHIVED".equals(t.status())) {
                throw new ApiException(ProblemCode.VALIDATION_FAILED, "“" + t.title() + "” is archived.");
            }
        }
        boolean already = jdbc.sql("SELECT EXISTS (SELECT 1 FROM node_exam_topic WHERE node_id = :n AND exam_id = :e)")
                .param("n", nodeId).param("e", examId).query(Boolean.class).single();
        int exams = jdbc.sql("SELECT count(DISTINCT exam_id) FROM node_exam_topic WHERE node_id = :n").param("n", nodeId)
                .query(Integer.class).single();
        if (!already && exams >= MAX_EXAMS_PER_NODE) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "Link at most " + MAX_EXAMS_PER_NODE
                    + " exams to one subtopic.");
        }
        // what the catalogue said just now; an exam that moved category takes its old links with it
        jdbc.sql("DELETE FROM linked_exam WHERE exam_id = :e AND category_id <> :c").param("e", examId)
                .param("c", categoryId).update();
        jdbc.sql("""
                INSERT INTO linked_exam (exam_id, category_id, title, slug, status, modes, as_of)
                VALUES (:e, :c, :title, :slug, :status, :modes, now())
                ON CONFLICT (exam_id) DO UPDATE SET title = EXCLUDED.title, slug = EXCLUDED.slug,
                       status = EXCLUDED.status, modes = EXCLUDED.modes, as_of = EXCLUDED.as_of""")
                .param("e", examId).param("c", categoryId).param("title", exam.title()).param("slug", exam.slug())
                .param("status", exam.status()).param("modes", exam.modes().toArray(new String[0])).update();
        jdbc.sql("DELETE FROM node_exam_topic WHERE node_id = :n AND exam_id = :e").param("n", nodeId)
                .param("e", examId).update();
        int position = 0;
        for (UUID id : wanted) {
            jdbc.sql("""
                    INSERT INTO node_exam_topic (node_id, category_id, exam_id, topic_id, topic_title, position, created_by)
                    VALUES (:n, :c, :e, :t, :title, :p, :actor)""")
                    .param("n", nodeId).param("c", categoryId).param("e", examId).param("t", id)
                    .param("title", topics.get(id).title()).param("p", position++).param("actor", actor).update();
        }
        audit.record(actor, "LESSON_EXAM_TOPICS_LINKED", "LEARNING_NODE", nodeId,
                Map.of("examId", examId.toString(), "topics", wanted.size()));
        return forNode(nodeId);
    }

    /** For a student on a published subtopic: published exams only, in the order they were first linked. */
    public List<PracticeExam> practice(UUID nodeId) {
        lessons.visibleSubtopic(nodeId);
        return links(nodeId, true).stream()
                .map(e -> new PracticeExam(e.examId(), e.title(), e.slug(), e.modes().contains("PRACTICE"), e.topics()))
                .toList();
    }

    private List<LinkedExam> links(UUID nodeId, boolean publishedOnly) {
        record Row(UUID examId, String title, String slug, String status, List<String> modes, UUID topicId,
                   String topicTitle, OffsetDateTime first) {
        }
        List<Row> rows = jdbc.sql("""
                        SELECT x.exam_id, x.title, x.slug, x.status, x.modes, l.topic_id, l.topic_title,
                               min(l.created_at) OVER (PARTITION BY l.exam_id) AS first_linked
                          FROM node_exam_topic l JOIN linked_exam x ON x.exam_id = l.exam_id
                         WHERE l.node_id = :n AND (NOT :published OR x.status = 'PUBLISHED')
                         ORDER BY first_linked, x.exam_id, l.position""")
                .param("n", nodeId).param("published", publishedOnly)
                .query((rs, i) -> new Row(rs.getObject("exam_id", UUID.class), rs.getString("title"),
                        rs.getString("slug"), rs.getString("status"),
                        List.of((String[]) rs.getArray("modes").getArray()), rs.getObject("topic_id", UUID.class),
                        rs.getString("topic_title"), rs.getObject("first_linked", OffsetDateTime.class)))
                .list();
        Map<UUID, LinkedExam> exams = new LinkedHashMap<>();
        for (Row r : rows) {
            exams.computeIfAbsent(r.examId(), k -> new LinkedExam(r.examId(), r.title(), r.slug(), r.status(), r.modes(),
                    new ArrayList<>())).topics().add(new LinkedTopic(r.topicId(), r.topicTitle()));
        }
        return List.copyOf(exams.values());
    }

    private void dropUnused(UUID examId) {
        jdbc.sql("""
                DELETE FROM linked_exam x WHERE x.exam_id = :e
                   AND NOT EXISTS (SELECT 1 FROM node_exam_topic l WHERE l.exam_id = x.exam_id)""")
                .param("e", examId).update();
    }

    /** The node must be on the level that holds sections (a subtopic). */
    private UUID subtopicCategory(UUID nodeId) {
        record Row(UUID categoryId, boolean holdsSections) {
        }
        Row row = jdbc.sql("""
                        SELECT n.category_id, t.holds_sections FROM learning_node n JOIN node_type t ON t.id = n.type_id
                         WHERE n.id = :n""")
                .param("n", nodeId).query((rs, i) -> new Row(rs.getObject(1, UUID.class), rs.getBoolean(2)))
                .optional().orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "Not found."));
        if (!row.holdsSections()) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "Exam topics are linked to subtopics, the level "
                    + "that holds sections.");
        }
        return row.categoryId();
    }
}
