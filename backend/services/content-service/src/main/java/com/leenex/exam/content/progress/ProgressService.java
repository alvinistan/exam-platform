package com.leenex.exam.content.progress;

import com.leenex.exam.content.events.Outbox;
import com.leenex.exam.content.lessons.LessonCatalogService;
import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import com.leenex.exam.platform.web.UuidV7;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Students' lesson progress and bookmarks (Learning Phase 10, DESIGN §3.7, decision D9). Every call is the signed-in
 * student's own; nothing here reads or changes another student's rows.
 */
@Service
public class ProgressService {

    /** A topic marked done, with the published version the student read. */
    public record TopicDone(UUID topicId, int versionNumber, OffsetDateTime completedAt) {
    }

    /**
     * A saved subtopic, or one topic on it, with what the page needs to link to it.
     *
     * @param topicId null when the whole subtopic is saved
     */
    public record Bookmark(UUID id, UUID categoryId, UUID chapterId, String chapterTitle, UUID nodeId, String nodeTitle,
                           String nodeExternalId, UUID topicId, String topicTitle, OffsetDateTime createdAt) {
    }

    static final int MAX_BOOKMARKS = 500;

    private final JdbcClient jdbc;
    private final LessonCatalogService lessons;
    private final Outbox outbox;

    public ProgressService(JdbcClient jdbc, LessonCatalogService lessons, Outbox outbox) {
        this.jdbc = jdbc;
        this.lessons = lessons;
        this.outbox = outbox;
    }

    /**
     * Marks a topic done for its current published version. Only a topic the student may read now and that has a
     * published lesson. Marking it again after a newer version records the newer one; LessonTopicCompleted is
     * published each time the recorded version changes.
     */
    @Transactional
    public TopicDone complete(UUID topicId, UUID studentId) {
        LessonCatalogService.ReadableTopic t = lessons.readableTopic(topicId, studentId, true);
        if (t.publishedVersion() == null) {
            throw new ApiException(ProblemCode.CONFLICT, "This topic's lesson isn't published yet.");
        }
        record Stored(int version, OffsetDateTime at, boolean changed) {
        }
        Stored stored = jdbc.sql("""
                        INSERT INTO topic_progress (student_id, section_topic_id, category_id, version_number)
                        VALUES (:s, :t, :c, :v)
                        ON CONFLICT (student_id, section_topic_id) DO UPDATE
                           SET version_number = EXCLUDED.version_number, completed_at = now()
                         WHERE topic_progress.version_number <> EXCLUDED.version_number
                        RETURNING version_number, completed_at""")
                .param("s", studentId).param("t", topicId).param("c", t.categoryId()).param("v", t.publishedVersion())
                .query((rs, i) -> new Stored(rs.getInt(1), rs.getObject(2, OffsetDateTime.class), true))
                .optional()
                .orElseGet(() -> jdbc.sql("""
                                SELECT version_number, completed_at FROM topic_progress
                                 WHERE student_id = :s AND section_topic_id = :t""")
                        .param("s", studentId).param("t", topicId)
                        .query((rs, i) -> new Stored(rs.getInt(1), rs.getObject(2, OffsetDateTime.class), false))
                        .single());
        if (stored.changed()) {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("studentId", studentId.toString());
            payload.put("categoryId", t.categoryId().toString());
            payload.put("nodeId", t.nodeId().toString());
            payload.put("nodeExternalId", t.nodeExternalId());
            payload.put("topicId", topicId.toString());
            payload.put("sectionKey", t.sectionKey());
            payload.put("versionNumber", stored.version());
            payload.put("completedAt", stored.at().toString());
            // the exam topics linked to the subtopic (D3), so learning-service can relate lessons to practice later
            payload.put("examTopicIds", jdbc.sql("SELECT DISTINCT topic_id::text FROM node_exam_topic WHERE node_id = :n")
                    .param("n", t.nodeId()).query(String.class).list());
            outbox.publish("LessonTopic", topicId, "LessonTopicCompleted", payload);
        }
        return new TopicDone(topicId, stored.version(), stored.at());
    }

    /** Takes the mark away. The topic only has to exist; a student can always clear their own row. */
    @Transactional
    public void reopen(UUID topicId, UUID studentId) {
        jdbc.sql("DELETE FROM topic_progress WHERE student_id = :s AND section_topic_id = :t")
                .param("s", studentId).param("t", topicId).update();
    }

    public List<LessonCatalogService.NodeProgress> chapter(UUID chapterId, UUID studentId) {
        return lessons.chapterProgress(chapterId, studentId);
    }

    public List<LessonCatalogService.NodeProgress> category(UUID categoryId, UUID studentId) {
        return lessons.categoryProgress(categoryId, studentId);
    }

    // --- bookmarks ---------------------------------------------------------------------------------------------------

    /** The student's bookmarks, newest first, leaving out pages and topics students can no longer see. */
    public List<Bookmark> bookmarks(UUID studentId) {
        record Row(UUID id, UUID categoryId, UUID nodeId, UUID topicId, OffsetDateTime at) {
        }
        List<Row> rows = jdbc.sql("""
                        SELECT id, category_id, node_id, section_topic_id, created_at FROM bookmark
                         WHERE student_id = :s ORDER BY created_at DESC, id""")
                .param("s", studentId)
                .query((rs, i) -> new Row(rs.getObject("id", UUID.class), rs.getObject("category_id", UUID.class),
                        rs.getObject("node_id", UUID.class), rs.getObject("section_topic_id", UUID.class),
                        rs.getObject("created_at", OffsetDateTime.class)))
                .list();
        Map<UUID, LessonCatalogService.SubtopicTitles> pages = new HashMap<>();
        List<Bookmark> out = new ArrayList<>();
        for (Row r : rows) {
            LessonCatalogService.SubtopicTitles page = pages.computeIfAbsent(r.nodeId(), id -> {
                try {
                    return lessons.subtopicTitles(id);
                } catch (ApiException gone) {
                    return null;
                }
            });
            if (page == null) {
                continue; // unpublished or moved out of reach: kept, but not shown
            }
            String topicTitle = null;
            if (r.topicId() != null) {
                topicTitle = page.topics().get(r.topicId());
                if (topicTitle == null) {
                    continue;
                }
            }
            out.add(new Bookmark(r.id(), r.categoryId(), page.chapterId(), page.chapterTitle(), r.nodeId(), page.title(),
                    page.externalId(), r.topicId(), topicTitle, r.at()));
        }
        return out;
    }

    /** Saves a subtopic (topicId null) or a topic on it; saving it again returns the existing bookmark. */
    @Transactional
    public Bookmark save(UUID nodeId, UUID topicId, UUID studentId) {
        UUID categoryId = lessons.visibleSubtopic(nodeId);
        if (topicId != null) {
            LessonCatalogService.ReadableTopic t = lessons.readableTopic(topicId, studentId, false);
            if (!t.nodeId().equals(nodeId)) {
                throw new ApiException(ProblemCode.VALIDATION_FAILED, "That topic isn't on this page.");
            }
        }
        UUID existing = find(nodeId, topicId, studentId);
        if (existing == null) {
            Integer count = jdbc.sql("SELECT count(*) FROM bookmark WHERE student_id = :s").param("s", studentId)
                    .query(Integer.class).single();
            if (count >= MAX_BOOKMARKS) {
                throw new ApiException(ProblemCode.CONFLICT, "You have " + MAX_BOOKMARKS
                        + " bookmarks, the most there can be. Remove some first.");
            }
            jdbc.sql("""
                    INSERT INTO bookmark (id, student_id, category_id, node_id, section_topic_id)
                    VALUES (:id, :s, :c, :n, :t) ON CONFLICT DO NOTHING""")
                    .param("id", UuidV7.generate()).param("s", studentId).param("c", categoryId).param("n", nodeId)
                    .param("t", topicId).update();
            existing = find(nodeId, topicId, studentId);
        }
        UUID id = existing;
        return bookmarks(studentId).stream().filter(b -> b.id().equals(id)).findFirst()
                .orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "Not found."));
    }

    @Transactional
    public void remove(UUID bookmarkId, UUID studentId) {
        int removed = jdbc.sql("DELETE FROM bookmark WHERE id = :id AND student_id = :s").param("id", bookmarkId)
                .param("s", studentId).update();
        if (removed == 0) {
            throw new ApiException(ProblemCode.NOT_FOUND, "Bookmark not found.");
        }
    }

    private UUID find(UUID nodeId, UUID topicId, UUID studentId) {
        return jdbc.sql("""
                        SELECT id FROM bookmark WHERE student_id = :s AND node_id = :n
                           AND section_topic_id IS NOT DISTINCT FROM CAST(:t AS uuid)""")
                .param("s", studentId).param("n", nodeId).param("t", topicId).query(UUID.class).optional().orElse(null);
    }
}
