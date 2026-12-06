package com.leenex.exam.content.documents;

import com.leenex.exam.content.media.LessonMediaService;
import com.leenex.exam.content.support.AuditLog;
import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Review and publication of lesson versions (Learning Phase 9, DESIGN §3.5 and decision D5).
 *
 * <pre>
 *   DRAFT ─submit→ IN_REVIEW ─approve→ APPROVED ─publish→ PUBLISHED ─(newer published)→ SUPERSEDED
 *                      │  └─send back→ DRAFT                     └─unpublish→ ARCHIVED
 *                      └─reject→ REJECTED          SUPERSEDED | ARCHIVED ─roll back→ PUBLISHED
 * </pre>
 *
 * Submitting is done by an admin (the studio is ADMIN only). Approving, sending back and rejecting are open to a
 * REVIEWER or an ADMIN; publishing, rolling back and unpublishing are ADMIN only — the controllers sit under
 * {@code /api/review/**} and {@code /api/admin/**} accordingly. The database refuses any other move (V5) and keeps a
 * version's content frozen once it leaves DRAFT (V4). Every move is a version event and an audit record.
 *
 * <p>Nothing here is automatic: AI output reaches students only after a person approved it and an admin published it.
 */
@Service
public class LessonReviewService {

    /** A version waiting for a reviewer (IN_REVIEW) or for an admin to publish it (APPROVED). */
    public record QueueItem(UUID documentId, UUID versionId, int number, String status, String sourceType,
                            String validationStatus, UUID topicId, String topicTitle, UUID nodeId, String nodeTitle,
                            String nodeExternalId, String sectionName, UUID categoryId, Integer publishedNumber,
                            OffsetDateTime submittedAt, UUID submittedBy) {
    }

    public record Queue(List<QueueItem> items, int total) {
    }

    /**
     * What a reviewer sees: the version, the published one it would replace (to compare), the media both use and
     * the document's history.
     */
    public record ReviewView(DocumentService.TopicInfo topic, UUID documentId, DocumentService.Version version,
                             DocumentService.Version published, Map<String, LessonMediaService.Media> media,
                             List<DocumentService.Event> events) {
    }

    /** Statuses the queue lists. */
    private static final Set<String> QUEUE_STATUSES = Set.of("IN_REVIEW", "APPROVED");

    private final JdbcClient jdbc;
    private final DocumentService documents;
    private final LessonMediaService media;
    private final AuditLog audit;

    public LessonReviewService(JdbcClient jdbc, DocumentService documents, LessonMediaService media, AuditLog audit) {
        this.jdbc = jdbc;
        this.documents = documents;
        this.media = media;
        this.audit = audit;
    }

    // --- submitting (ADMIN) -----------------------------------------------------------------------------------------

    /**
     * Sends the draft for review. {@code editVersion} must be the draft's current one, so what goes to review is what
     * the admin last saw. The draft is checked again first; a draft with problems, or an empty one, stays a draft.
     */
    @Transactional
    public DocumentService.TopicDocument submit(UUID documentId, int editVersion, String note, UUID actor) {
        lockDocument(documentId);
        DocumentService.TopicInfo topic = documents.topicOfDocument(documentId);
        DocumentService.Version draft = withStatus(documentId, "DRAFT")
                .orElseThrow(() -> new ApiException(ProblemCode.CONFLICT, "There is no draft to send for review."));
        if (draft.editVersion() != editVersion) {
            throw new ApiException(ProblemCode.CONFLICT,
                    "The draft changed since you opened it. Reload, check it, then send it again.",
                    Map.of("currentEditVersion", draft.editVersion()));
        }
        List<DocumentService.Check> report = documents.recheckDraft(draft, topic);
        List<DocumentService.Check> errors = report.stream().filter(c -> "ERROR".equals(c.level())).toList();
        if (!errors.isEmpty()) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, errors.size() == 1 ? errors.get(0).message()
                    : "This draft has " + errors.size() + " problems; fix them before sending it for review.",
                    Map.of("checks", errors));
        }
        move(documentId, draft, "DRAFT", "IN_REVIEW", "SUBMITTED", note, actor);
        return documents.forTopic(topic.topicId());
    }

    // --- reviewing (REVIEWER or ADMIN) ------------------------------------------------------------------------------

    public Queue queue(String status, UUID categoryId, int page, int size) {
        if (!QUEUE_STATUSES.contains(status)) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "status must be IN_REVIEW or APPROVED.");
        }
        if (page < 0 || size < 1 || size > 100) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "page must be 0 or more and size 1 to 100.");
        }
        String from = """
                  FROM document_version v
                  JOIN content_document d ON d.id = v.document_id
                  JOIN section_topic t ON t.id = d.section_topic_id
                  JOIN learning_node n ON n.id = t.node_id
                  JOIN section_definition s ON s.id = t.section_id
                 WHERE v.status = :status AND (CAST(:c AS uuid) IS NULL OR t.category_id = CAST(:c AS uuid))""";
        int total = jdbc.sql("SELECT count(*) " + from).param("status", status).param("c", categoryId)
                .query(Integer.class).single();
        List<QueueItem> items = jdbc.sql("""
                        SELECT v.document_id, v.id, v.number, v.status, v.source_type, v.validation_status,
                               t.id AS topic_id, t.title AS topic_title, n.id AS node_id, n.title AS node_title,
                               n.external_id, s.name AS section_name, t.category_id,
                               (SELECT p.number FROM document_version p
                                 WHERE p.document_id = v.document_id AND p.status = 'PUBLISHED') AS published_number,
                               e.created_at AS submitted_at, e.actor_id AS submitted_by
                        """ + from.replace("WHERE v.status", """
                          LEFT JOIN LATERAL (SELECT created_at, actor_id FROM version_event
                                              WHERE version_id = v.id AND action = 'SUBMITTED'
                                              ORDER BY created_at DESC LIMIT 1) e ON true
                         WHERE v.status""") + """

                         ORDER BY e.created_at NULLS LAST, v.id
                         LIMIT :size OFFSET :offset""")
                .param("status", status).param("c", categoryId).param("size", size).param("offset", page * size)
                .query((rs, i) -> new QueueItem(rs.getObject("document_id", UUID.class), rs.getObject("id", UUID.class),
                        rs.getInt("number"), rs.getString("status"), rs.getString("source_type"),
                        rs.getString("validation_status"), rs.getObject("topic_id", UUID.class),
                        rs.getString("topic_title"), rs.getObject("node_id", UUID.class), rs.getString("node_title"),
                        rs.getString("external_id"), rs.getString("section_name"),
                        rs.getObject("category_id", UUID.class), (Integer) rs.getObject("published_number"),
                        rs.getObject("submitted_at", OffsetDateTime.class), rs.getObject("submitted_by", UUID.class)))
                .list();
        return new Queue(items, total);
    }

    public ReviewView view(UUID documentId, int number) {
        DocumentService.TopicInfo topic = documents.topicOfDocument(documentId);
        DocumentService.Version v = documents.version(documentId, number);
        DocumentService.Version published = withStatus(documentId, "PUBLISHED").orElse(null);
        List<String> keys = new ArrayList<>(v.mediaKeys());
        if (published != null) {
            keys.addAll(published.mediaKeys());
        }
        DocumentService.Document d = documents.forTopic(topic.topicId()).document();
        return new ReviewView(topic, documentId, v, published, media.byKeys(topic.categoryId(), keys), d.events());
    }

    @Transactional
    public ReviewView approve(UUID documentId, int number, String note, UUID actor) {
        lockDocument(documentId);
        DocumentService.Version v = expect(documentId, number, "IN_REVIEW", "approved");
        move(documentId, v, "IN_REVIEW", "APPROVED", "APPROVED", note, actor);
        return view(documentId, number);
    }

    /** Back to the author as a draft, with a note saying what to change. */
    @Transactional
    public ReviewView sendBack(UUID documentId, int number, String note, UUID actor) {
        requireNote(note, "Say what should change, so the author knows.");
        lockDocument(documentId);
        DocumentService.Version v = expect(documentId, number, "IN_REVIEW", "sent back");
        move(documentId, v, "IN_REVIEW", "DRAFT", "SENT_BACK", note, actor);
        return view(documentId, number);
    }

    /** Final: the version is kept for the record but can't be edited, sent again or published. */
    @Transactional
    public ReviewView reject(UUID documentId, int number, String note, UUID actor) {
        requireNote(note, "Give the reason it is rejected.");
        lockDocument(documentId);
        DocumentService.Version v = expect(documentId, number, "IN_REVIEW", "rejected");
        move(documentId, v, "IN_REVIEW", "REJECTED", "REJECTED", note, actor);
        return view(documentId, number);
    }

    // --- publishing (ADMIN) -----------------------------------------------------------------------------------------

    /** Publishes an approved version; the one students saw until now becomes SUPERSEDED. */
    @Transactional
    public DocumentService.TopicDocument publish(UUID documentId, int number, String note, UUID actor) {
        lockDocument(documentId);
        DocumentService.TopicInfo topic = documents.topicOfDocument(documentId);
        DocumentService.Version v = expect(documentId, number, "APPROVED", "published");
        requirePublishableMedia(topic, v);
        supersedeCurrent(documentId, actor);
        move(documentId, v, "APPROVED", "PUBLISHED", "PUBLISHED", note, actor);
        return documents.forTopic(topic.topicId());
    }

    /**
     * Shows students an earlier version again: a SUPERSEDED one (roll back) or an ARCHIVED one (publish again). It
     * was reviewed when it was first published; its media are checked again.
     */
    @Transactional
    public DocumentService.TopicDocument rollBack(UUID documentId, int number, String note, UUID actor) {
        lockDocument(documentId);
        DocumentService.TopicInfo topic = documents.topicOfDocument(documentId);
        DocumentService.Version v = documents.version(documentId, number);
        if (!"SUPERSEDED".equals(v.status()) && !"ARCHIVED".equals(v.status())) {
            throw new ApiException(ProblemCode.CONFLICT, "Only a version that was published before can be put back ("
                    + "this one is " + v.status().toLowerCase().replace('_', ' ') + ").");
        }
        requirePublishableMedia(topic, v);
        supersedeCurrent(documentId, actor);
        move(documentId, v, v.status(), "PUBLISHED", "ROLLED_BACK", note, actor);
        return documents.forTopic(topic.topicId());
    }

    /** Takes the lesson away from students; the topic shows "being written" until a version is published again. */
    @Transactional
    public DocumentService.TopicDocument unpublish(UUID documentId, String note, UUID actor) {
        requireNote(note, "Give the reason students no longer see it.");
        lockDocument(documentId);
        DocumentService.TopicInfo topic = documents.topicOfDocument(documentId);
        DocumentService.Version v = withStatus(documentId, "PUBLISHED")
                .orElseThrow(() -> new ApiException(ProblemCode.CONFLICT, "Nothing is published for this topic."));
        move(documentId, v, "PUBLISHED", "ARCHIVED", "UNPUBLISHED", note, actor);
        return documents.forTopic(topic.topicId());
    }

    // --- helpers ----------------------------------------------------------------------------------------------------

    private void supersedeCurrent(UUID documentId, UUID actor) {
        withStatus(documentId, "PUBLISHED").ifPresent(current ->
                move(documentId, current, "PUBLISHED", "SUPERSEDED", null, null, actor));
    }

    /**
     * Every file the version uses must still exist in the category, be checked, and have known rights. A rights
     * question is a reason not to show a file to students, so publishing waits for it.
     */
    private void requirePublishableMedia(DocumentService.TopicInfo topic, DocumentService.Version v) {
        Map<String, LessonMediaService.Media> found = media.byKeys(topic.categoryId(), v.mediaKeys());
        List<Map<String, String>> problems = new ArrayList<>();
        for (String key : v.mediaKeys()) {
            LessonMediaService.Media m = found.get(key);
            String reason = m == null ? "is no longer in this category's media"
                    : "UNKNOWN".equals(m.rightsStatus()) ? "has unknown rights"
                    : !"CHECKED".equals(m.reviewStatus()) ? "hasn't been checked" : null;
            if (reason != null) {
                Map<String, String> p = new LinkedHashMap<>();
                p.put("key", key);
                p.put("name", m == null ? key : m.fileName() != null ? m.fileName() : m.altText() != null ? m.altText() : key);
                p.put("reason", reason);
                problems.add(p);
            }
        }
        if (!problems.isEmpty()) {
            throw new ApiException(ProblemCode.PUBLISH_BLOCKED, problems.size() == 1
                    ? "“" + problems.get(0).get("name") + "” " + problems.get(0).get("reason")
                            + "; record it in Media, then publish."
                    : problems.size() + " files this lesson uses aren't ready; record them in Media, then publish.",
                    Map.of("mediaProblems", problems));
        }
    }

    /** Moves the version; {@code action} null records no event (the superseded version is part of a publish). */
    private void move(UUID documentId, DocumentService.Version v, String from, String to, String action, String note,
                      UUID actor) {
        int changed = jdbc.sql("UPDATE document_version SET status = :to WHERE id = :id AND status = :from")
                .param("to", to).param("id", v.id()).param("from", from).update();
        if (changed != 1) {
            throw new ApiException(ProblemCode.CONFLICT, "This version changed while you were looking at it. Reload.");
        }
        String clean = note == null || note.isBlank() ? null : note.strip();
        if (action != null) {
            documents.recordEvent(documentId, v, action, from, to, clean, actor);
            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("documentId", documentId.toString());
            summary.put("version", v.number());
            summary.put("from", from);
            summary.put("to", to);
            audit.record(actor, "LESSON_" + action, "LESSON_VERSION", v.id(), summary);
        }
    }

    private DocumentService.Version expect(UUID documentId, int number, String status, String verb) {
        DocumentService.Version v = documents.version(documentId, number);
        if (!status.equals(v.status())) {
            throw new ApiException(ProblemCode.CONFLICT, "Version " + number + " is "
                    + v.status().toLowerCase().replace('_', ' ') + ", so it can't be " + verb + ".");
        }
        return v;
    }

    private java.util.Optional<DocumentService.Version> withStatus(UUID documentId, String status) {
        return jdbc.sql("SELECT id FROM document_version WHERE document_id = :d AND status = :s")
                .param("d", documentId).param("s", status).query(UUID.class).optional().map(documents::versionOf);
    }

    /** One change at a time per document: two admins publishing at once wait for each other. */
    private void lockDocument(UUID documentId) {
        jdbc.sql("SELECT id FROM content_document WHERE id = :d FOR UPDATE").param("d", documentId).query(UUID.class)
                .optional().orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "Document not found."));
    }

    private static void requireNote(String note, String message) {
        if (note == null || note.isBlank()) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, message);
        }
        if (note.length() > 2000) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "Keep the note to 2,000 characters.");
        }
    }
}
