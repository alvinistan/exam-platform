package com.leenex.exam.catalog.category;

import com.leenex.exam.catalog.media.MediaStorage;
import com.leenex.exam.catalog.support.AuditLog;
import com.leenex.exam.catalog.support.Outbox;
import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Deletes a category with everything in it: its exams, the subjects only those exams use (with their modules, topics,
 * questions in both banks and pictures), imports and AI links. Only when nothing was used: no exam is published, no
 * student or guest has an attempt, nobody used or bought one, and no plan or offer includes them (owner's decision,
 * 30 Nov). Used exams are archived instead, so nothing a student did or paid for is lost.
 *
 * <p>The other services are asked first, with the admin's own sign-in; then knowledge-service lets go of the category
 * and content-service removes its lesson tree (refused while a lesson is published, ADR-021); then everything here is
 * deleted in one transaction, and the files after it commits. Subjects that another exam also
 * uses are kept, with their questions.
 */
@Service
public class CategoryDeletion {

    private static final Logger log = LoggerFactory.getLogger(CategoryDeletion.class);
    private static final List<String> BANKS = List.of("bank_trial", "bank_main");

    public record ExamItem(UUID id, String title, String status, int attempts, int students) {
    }

    /** What would be deleted, and why it can't be when {@code blockers} isn't empty. */
    public record Preview(UUID categoryId, String name, List<ExamItem> exams, int subjects, int topics, int questions,
                          int pictures, List<String> keptSubjects, OtherServices.KnowledgeCounts library,
                          OtherServices.LessonUsage lessons, List<String> blockers) {
    }

    public record Deleted(String name, int exams, int subjects, int topics, int questions, int pictures,
                          int curriculaMoved, int lessonItemsRemoved) {
    }

    private record Scope(String name, List<ExamItem> exams, List<UUID> subjectIds, List<String> keptSubjects,
                         List<UUID> topicIds) {
    }

    private final JdbcClient jdbc;
    private final OtherServices others;
    private final TransactionTemplate tx;
    private final Outbox outbox;
    private final AuditLog audit;
    private final MediaStorage media;

    public CategoryDeletion(JdbcClient jdbc, OtherServices others, TransactionTemplate tx, Outbox outbox, AuditLog audit,
                            MediaStorage media) {
        this.jdbc = jdbc;
        this.others = others;
        this.tx = tx;
        this.outbox = outbox;
        this.audit = audit;
        this.media = media;
    }

    public Preview preview(UUID categoryId, String authorization) {
        Scope scope = scope(categoryId);
        List<UUID> examIds = scope.exams().stream().map(ExamItem::id).toList();
        Map<UUID, OtherServices.Attempts> attempts = new LinkedHashMap<>();
        others.attempts(examIds, authorization).forEach(a -> attempts.put(a.examId(), a));
        OtherServices.Billing billing = others.billing(categoryId, examIds, authorization);
        Map<UUID, Integer> buyers = new LinkedHashMap<>();
        billing.exams().forEach(u -> buyers.put(u.examId(), u.students()));
        OtherServices.KnowledgeCounts library = others.knowledge(categoryId, authorization);
        OtherServices.LessonUsage lessons = others.lessons(categoryId, authorization);

        List<String> blockers = new ArrayList<>();
        List<ExamItem> exams = new ArrayList<>();
        for (ExamItem e : scope.exams()) {
            OtherServices.Attempts a = attempts.get(e.id());
            int tried = a == null ? 0 : a.attempts();
            int students = Math.max(a == null ? 0 : a.students(), buyers.getOrDefault(e.id(), 0));
            exams.add(new ExamItem(e.id(), e.title(), e.status(), tried, students));
            if ("PUBLISHED".equals(e.status())) {
                blockers.add("“" + e.title() + "” is published. Archive it first.");
            }
            if (tried > 0 || students > 0) {
                blockers.add("“" + e.title() + "” has been used (" + plural(tried, "attempt") + ", "
                        + plural(students, "student") + "). Exams students have used are kept; archive it instead.");
            }
        }
        for (OtherServices.Sold s : billing.sold()) {
            blockers.add(("PLAN".equals(s.kind()) ? "The plan “" : "The offer “") + s.name()
                    + "” includes these exams or this category. Remove them from it first.");
        }
        if (lessons.publishedNodes() > 0) {
            blockers.add("Learning has " + plural(lessons.publishedNodes(), "published lesson item") + " in this category."
                    + " Unpublish them in Admin → Learning first.");
        }
        int[] counts = counts(scope.topicIds());
        return new Preview(categoryId, scope.name(), exams, scope.subjectIds().size(), scope.topicIds().size(), counts[0],
                counts[1], scope.keptSubjects(), library, lessons, blockers);
    }

    /** Deletes the category after checking again; {@code typedName} must be the category's name. */
    public Deleted delete(UUID categoryId, String typedName, String authorization, UUID actor) {
        Preview p = preview(categoryId, authorization);
        if (typedName == null || !typedName.strip().equals(p.name().strip())) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "Type the category's name exactly to delete it.");
        }
        if (!p.blockers().isEmpty()) {
            throw new ApiException(ProblemCode.CONFLICT, "This category can't be deleted: " + p.blockers().getFirst(),
                    Map.of("blockers", p.blockers()));
        }
        int moved = others.detachKnowledge(categoryId, authorization);
        int lessonItems = others.purgeLessons(categoryId, authorization).nodes();
        Set<String> files = new LinkedHashSet<>();
        Deleted deleted = tx.execute(t -> purge(categoryId, actor, moved, lessonItems, files));
        for (String key : files) {
            try {
                media.delete(key);
            } catch (RuntimeException e) {
                log.warn("Picture {} of deleted category {} stays on disk: {}", key, categoryId, e.toString());
            }
        }
        return deleted;
    }

    private Deleted purge(UUID categoryId, UUID actor, int curriculaMoved, int lessonItems, Set<String> files) {
        jdbc.sql("SELECT id FROM catalog.exam_category WHERE id = :c FOR UPDATE").param("c", categoryId)
                .query(UUID.class).optional()
                .orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "Category not found."));
        Scope scope = scope(categoryId); // again, under the lock
        if (scope.exams().stream().anyMatch(e -> "PUBLISHED".equals(e.status()))) {
            throw new ApiException(ProblemCode.CONFLICT, "An exam in this category was published meanwhile. Archive it first.");
        }
        UUID[] exams = scope.exams().stream().map(ExamItem::id).toArray(UUID[]::new);
        UUID[] topics = scope.topicIds().toArray(UUID[]::new);
        UUID[] subjects = scope.subjectIds().toArray(UUID[]::new);
        int[] counts = counts(scope.topicIds());

        jdbc.sql("SET LOCAL catalog.purging = 'on'").update();
        Set<String> keys = new LinkedHashSet<>();
        for (String bank : BANKS) {
            String versions = "SELECT v.id FROM " + bank + ".question_version v JOIN " + bank
                    + ".question q ON q.id = v.question_id WHERE q.topic_id = ANY (:t)";
            keys.addAll(jdbc.sql("SELECT stem_media_key FROM " + bank + ".question_version WHERE stem_media_key IS NOT NULL"
                    + " AND id IN (" + versions + ")").param("t", topics).query(String.class).list());
            keys.addAll(jdbc.sql("SELECT media_key FROM " + bank + ".question_option WHERE media_key IS NOT NULL"
                    + " AND version_id IN (" + versions + ")").param("t", topics).query(String.class).list());
            jdbc.sql("DELETE FROM catalog.ai_provenance WHERE question_id IN (SELECT id FROM " + bank
                    + ".question WHERE topic_id = ANY (:t))").param("t", topics).update();
            jdbc.sql("DELETE FROM " + bank + ".question_option WHERE version_id IN (" + versions + ")")
                    .param("t", topics).update();
            jdbc.sql("DELETE FROM " + bank + ".question_version WHERE id IN (" + versions + ")").param("t", topics).update();
            jdbc.sql("DELETE FROM " + bank + ".question WHERE topic_id = ANY (:t)").param("t", topics).update();
        }
        // misconceptions of these topics: deleted, unless a question elsewhere still names one
        jdbc.sql("UPDATE catalog.misconception m SET topic_id = NULL WHERE m.topic_id = ANY (:t) AND ("
                        + "EXISTS (SELECT 1 FROM bank_trial.question_option o WHERE o.misconception_id = m.id) OR "
                        + "EXISTS (SELECT 1 FROM bank_main.question_option o WHERE o.misconception_id = m.id))")
                .param("t", topics).update();
        jdbc.sql("DELETE FROM catalog.misconception WHERE topic_id = ANY (:t)").param("t", topics).update();
        keys.addAll(jdbc.sql("SELECT cover_media_key FROM catalog.exam WHERE id = ANY (:e) AND cover_media_key IS NOT NULL")
                .param("e", exams).query(String.class).list());
        jdbc.sql("DELETE FROM catalog.question_import WHERE exam_id = ANY (:e)").param("e", exams).update();
        jdbc.sql("DELETE FROM catalog.exam_slug_history WHERE exam_id = ANY (:e)").param("e", exams).update();
        jdbc.sql("DELETE FROM catalog.exam WHERE id = ANY (:e)").param("e", exams).update(); // links and modes cascade
        jdbc.sql("DELETE FROM catalog.topic WHERE id = ANY (:t)").param("t", topics).update();
        jdbc.sql("DELETE FROM catalog.module WHERE subject_id = ANY (:s)").param("s", subjects).update();
        jdbc.sql("DELETE FROM catalog.subject WHERE id = ANY (:s)").param("s", subjects).update();
        jdbc.sql("DELETE FROM catalog.exam_category WHERE id = :c").param("c", categoryId).update();
        // pictures nothing else uses any more
        for (String key : keys) {
            int left = jdbc.sql("""
                            SELECT (SELECT count(*) FROM bank_trial.question_version WHERE stem_media_key = :k)
                                 + (SELECT count(*) FROM bank_trial.question_option WHERE media_key = :k)
                                 + (SELECT count(*) FROM bank_main.question_version WHERE stem_media_key = :k)
                                 + (SELECT count(*) FROM bank_main.question_option WHERE media_key = :k)
                                 + (SELECT count(*) FROM catalog.exam WHERE cover_media_key = :k)""")
                    .param("k", key).query(Integer.class).single();
            if (left == 0) {
                jdbc.sql("DELETE FROM catalog.media_object WHERE key = :k").param("k", key).update();
                files.add(key);
            }
        }
        for (ExamItem e : scope.exams()) {
            outbox.publish("Exam", e.id(), "ExamDeleted", Map.of("examId", e.id().toString(), "categoryId",
                    categoryId.toString()));
        }
        outbox.publish("ExamCategory", categoryId, "CategoryDeleted", Map.of("categoryId", categoryId.toString()));
        Deleted deleted = new Deleted(scope.name(), exams.length, subjects.length, topics.length, counts[0], files.size(),
                curriculaMoved, lessonItems);
        audit.record(actor, "CATEGORY_DELETED", "CATEGORY", categoryId, Map.of("name", scope.name(), "exams",
                scope.exams().stream().map(ExamItem::title).toList(), "subjects", subjects.length, "topics", topics.length,
                "questions", counts[0], "pictures", files.size(), "curriculaMoved", curriculaMoved, "lessonItemsRemoved", lessonItems));
        return deleted;
    }

    private Scope scope(UUID categoryId) {
        String name = jdbc.sql("SELECT name FROM catalog.exam_category WHERE id = :c").param("c", categoryId)
                .query(String.class).optional()
                .orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "Category not found."));
        List<ExamItem> exams = jdbc.sql("SELECT id, title, status FROM catalog.exam WHERE category_id = :c ORDER BY title")
                .param("c", categoryId)
                .query((rs, i) -> new ExamItem(rs.getObject("id", UUID.class), rs.getString("title"), rs.getString("status"),
                        0, 0))
                .list();
        UUID[] examIds = exams.stream().map(ExamItem::id).toArray(UUID[]::new);
        record SubjectRow(UUID id, String title, String otherExam) {
        }
        List<SubjectRow> subjects = jdbc.sql("""
                        SELECT s.id, s.title,
                               (SELECT e.title FROM catalog.exam_subject x JOIN catalog.exam e ON e.id = x.exam_id
                                 WHERE x.subject_id = s.id AND NOT (x.exam_id = ANY (:e)) ORDER BY e.title LIMIT 1) AS other
                          FROM catalog.subject s
                         WHERE s.id IN (SELECT subject_id FROM catalog.exam_subject WHERE exam_id = ANY (:e))
                         ORDER BY s.title""")
                .param("e", examIds)
                .query((rs, i) -> new SubjectRow(rs.getObject("id", UUID.class), rs.getString("title"), rs.getString("other")))
                .list();
        List<UUID> deleted = subjects.stream().filter(s -> s.otherExam() == null).map(SubjectRow::id).toList();
        List<String> kept = subjects.stream().filter(s -> s.otherExam() != null)
                .map(s -> s.title() + " (also used by “" + s.otherExam() + "”)").toList();
        List<UUID> topics = jdbc.sql("""
                        SELECT t.id FROM catalog.topic t JOIN catalog.module m ON m.id = t.module_id
                         WHERE m.subject_id = ANY (:s)""")
                .param("s", deleted.toArray(UUID[]::new)).query(UUID.class).list();
        return new Scope(name, exams, deleted, kept, topics);
    }

    /** [questions in both banks, distinct pictures] under these topics. */
    private int[] counts(List<UUID> topicIds) {
        UUID[] t = topicIds.toArray(UUID[]::new);
        int questions = 0;
        Set<String> pictures = new LinkedHashSet<>();
        for (String bank : BANKS) {
            questions += jdbc.sql("SELECT count(*) FROM " + bank + ".question WHERE topic_id = ANY (:t)").param("t", t)
                    .query(Integer.class).single();
            pictures.addAll(jdbc.sql("SELECT v.stem_media_key FROM " + bank + ".question_version v JOIN " + bank
                            + ".question q ON q.id = v.question_id WHERE q.topic_id = ANY (:t) AND v.stem_media_key IS NOT NULL")
                    .param("t", t).query(String.class).list());
            pictures.addAll(jdbc.sql("SELECT o.media_key FROM " + bank + ".question_option o JOIN " + bank
                            + ".question_version v ON v.id = o.version_id JOIN " + bank
                            + ".question q ON q.id = v.question_id WHERE q.topic_id = ANY (:t) AND o.media_key IS NOT NULL")
                    .param("t", t).query(String.class).list());
        }
        return new int[] {questions, pictures.size()};
    }

    private static String plural(int n, String word) {
        return n + " " + word + (n == 1 ? "" : "s");
    }
}
