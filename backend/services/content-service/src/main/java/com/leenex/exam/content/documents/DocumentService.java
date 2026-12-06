package com.leenex.exam.content.documents;

import com.leenex.exam.content.media.LessonMediaService;
import com.leenex.exam.content.support.AuditLog;
import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import com.leenex.exam.platform.web.UuidV7;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Lesson documents and their versions (DESIGN §3.5). Each section topic has at most one document; a document has at
 * most one draft, which is the only version whose content changes. Phase 7 creates, saves and discards drafts; Phase 9
 * ({@link LessonReviewService}) moves a version through review and publication. A document has at most one version in
 * progress — a draft, a version in review, or an approved one waiting to be published — so a new draft waits until
 * that one is published, sent back or rejected.
 *
 * <p>Every save checks the body against the block allowlist and the topic's section, and refuses it with the list of
 * problems when it doesn't pass. A body that passes may still have warnings (for example an image whose rights are
 * unknown); those are stored as its validation report.
 */
@Service
public class DocumentService {

    public record Check(String level, String code, String message, String path) {
    }

    public record TopicInfo(UUID topicId, String title, String description, UUID nodeId, String nodeTitle,
                            String nodeExternalId, UUID sectionId, String sectionKey, String sectionName,
                            UUID categoryId, List<String> allowedBlocks) {
    }

    /** @param generationRequestIds the AI generation requests whose output went into the version */
    public record VersionHeader(UUID id, int number, String status, String sourceType, String validationStatus,
                                List<UUID> generationRequestIds, UUID updatedBy, OffsetDateTime updatedAt,
                                OffsetDateTime createdAt) {
    }

    /**
     * A version in full. The provenance fields come from knowledge-service's generation requests (Learning Phase 8),
     * never from the browser: which prompts and models wrote parts of it, the knowledge records cited, the package,
     * and the AI cost.
     */
    public record Version(UUID id, int number, String status, JsonNode body, String sourceType, String validationStatus,
                          List<Check> validationReport, int editVersion, Integer baseVersionNumber,
                          List<String> mediaKeys, int words, List<UUID> generationRequestIds, JsonNode promptRefs,
                          JsonNode modelRefs, List<String> knowledgeIds, String packageVersion, BigDecimal costUsd,
                          UUID updatedBy, OffsetDateTime updatedAt, OffsetDateTime createdAt) {
    }

    public record Event(UUID id, int versionNumber, String action, String fromStatus, String toStatus, String note,
                        UUID actorId, OffsetDateTime createdAt) {
    }

    /** @param pending the version in review or approved and waiting to be published, if any */
    public record Document(UUID id, Version draft, Version pending, VersionHeader published, List<VersionHeader> versions,
                           List<Event> events) {
    }

    /** One topic's document as the studio shows it, with the media its draft and published version use. */
    public record TopicDocument(TopicInfo topic, Document document, Map<String, LessonMediaService.Media> media) {
    }

    /** A topic's document state, for lists. */
    public record TopicState(UUID topicId, UUID documentId, Integer draftNumber, String draftValidation,
                             Integer pendingNumber, String pendingStatus, Integer publishedNumber,
                             OffsetDateTime updatedAt) {
    }

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final LessonMediaService media;
    private final KnowledgeClient knowledge;
    private final AuditLog audit;

    public DocumentService(JdbcClient jdbc, JsonMapper json, LessonMediaService media, KnowledgeClient knowledge,
                           AuditLog audit) {
        this.jdbc = jdbc;
        this.json = json;
        this.media = media;
        this.knowledge = knowledge;
        this.audit = audit;
    }

    // --- reading ----------------------------------------------------------------------------------------------------

    public TopicDocument forTopic(UUID topicId) {
        TopicInfo topic = topic(topicId);
        Optional<UUID> documentId = documentOf(topicId);
        if (documentId.isEmpty()) {
            return new TopicDocument(topic, null, Map.of());
        }
        Document document = document(documentId.get());
        Set<String> keys = new LinkedHashSet<>();
        if (document.draft() != null) {
            keys.addAll(document.draft().mediaKeys());
        }
        if (document.pending() != null) {
            keys.addAll(document.pending().mediaKeys());
        }
        if (document.published() != null) {
            keys.addAll(version(documentId.get(), document.published().number()).mediaKeys());
        }
        return new TopicDocument(topic, document, media.byKeys(topic.categoryId(), keys));
    }

    /** One version of a document, with the media it uses. */
    public Map<String, Object> versionWithMedia(UUID documentId, int number) {
        Version v = version(documentId, number);
        UUID categoryId = jdbc.sql("SELECT category_id FROM content_document WHERE id = :d").param("d", documentId)
                .query(UUID.class).single();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("version", v);
        out.put("media", media.byKeys(categoryId, v.mediaKeys()));
        return out;
    }

    /** The document state of every topic on a subtopic. */
    public List<TopicState> statesForNode(UUID nodeId) {
        return jdbc.sql("""
                        SELECT t.id AS topic_id, d.id AS document_id,
                               dr.number AS draft_number, dr.validation_status AS draft_validation,
                               pe.number AS pending_number, pe.status AS pending_status,
                               pub.number AS published_number,
                               greatest(dr.updated_at, pe.updated_at, pub.updated_at) AS updated_at
                          FROM section_topic t
                          LEFT JOIN content_document d ON d.section_topic_id = t.id
                          LEFT JOIN document_version dr ON dr.document_id = d.id AND dr.status = 'DRAFT'
                          LEFT JOIN document_version pe ON pe.document_id = d.id AND pe.status IN ('IN_REVIEW', 'APPROVED')
                          LEFT JOIN document_version pub ON pub.document_id = d.id AND pub.status = 'PUBLISHED'
                         WHERE t.node_id = :n
                         ORDER BY t.position""")
                .param("n", nodeId)
                .query((rs, i) -> new TopicState(rs.getObject("topic_id", UUID.class),
                        rs.getObject("document_id", UUID.class), (Integer) rs.getObject("draft_number"),
                        rs.getString("draft_validation"), (Integer) rs.getObject("pending_number"),
                        rs.getString("pending_status"), (Integer) rs.getObject("published_number"),
                        rs.getObject("updated_at", OffsetDateTime.class)))
                .list();
    }

    // --- drafts -----------------------------------------------------------------------------------------------------

    /**
     * Opens a draft for the topic, creating its document the first time. The draft starts from {@code fromNumber}, or
     * from the published version, or empty.
     */
    @Transactional
    public TopicDocument createDraft(UUID topicId, Integer fromNumber, UUID actor) {
        TopicInfo topic = lockTopic(topicId);
        UUID documentId = documentOf(topicId).orElseGet(() -> {
            UUID id = UuidV7.generate();
            jdbc.sql("""
                    INSERT INTO content_document (id, section_topic_id, category_id, created_by)
                    VALUES (:id, :t, :c, :actor)""")
                    .param("id", id).param("t", topicId).param("c", topic.categoryId()).param("actor", actor).update();
            return id;
        });
        refuseWhileInProgress(documentId);
        Version base = null;
        if (fromNumber != null) {
            base = version(documentId, fromNumber);
        } else {
            Integer published = jdbc.sql("SELECT number FROM document_version WHERE document_id = :d AND status = 'PUBLISHED'")
                    .param("d", documentId).query(Integer.class).optional().orElse(null);
            if (published != null) {
                base = version(documentId, published);
            }
        }
        JsonNode body = base == null ? json.readTree("{\"type\":\"doc\",\"content\":[{\"type\":\"paragraph\"}]}")
                : base.body();
        openDraft(documentId, topic, body, base == null ? null : base.id(), "MANUAL",
                base == null ? null : "From version " + base.number(), actor);
        return forTopic(topicId);
    }

    /** Inserts the document's draft. A body that no longer fits the section is kept, marked FAILED, to be fixed. */
    private UUID openDraft(UUID documentId, TopicInfo topic, JsonNode body, UUID baseId, String sourceType, String note,
                           UUID actor) {
        refuseWhileInProgress(documentId);
        Checked checked = check(topic, body);
        // numbers are never reused, not even a discarded draft's (its events keep it)
        int number = jdbc.sql("""
                        SELECT greatest((SELECT coalesce(max(number), 0) FROM document_version WHERE document_id = :d),
                                        (SELECT coalesce(max(version_number), 0) FROM version_event WHERE document_id = :d)) + 1""")
                .param("d", documentId).query(Integer.class).single();
        UUID versionId = UuidV7.generate();
        jdbc.sql("""
                INSERT INTO document_version (id, document_id, number, status, body, body_text, media_keys,
                                              base_version_id, source_type, validation_status, validation_report,
                                              created_by, updated_by)
                VALUES (:id, :d, :n, 'DRAFT', CAST(:body AS jsonb), :text, :keys, :base, :source, :status,
                        CAST(:report AS jsonb), :actor, :actor)""")
                .param("id", versionId).param("d", documentId).param("n", number)
                .param("body", json.writeValueAsString(checked.result().valid() ? checked.result().body() : body))
                .param("text", checked.result().text())
                .param("keys", checked.result().mediaKeys().toArray(String[]::new))
                .param("base", baseId).param("source", sourceType).param("status", checked.status())
                .param("report", json.writeValueAsString(checked.report())).param("actor", actor).update();
        event(documentId, versionId, number, "DRAFT_CREATED", null, "DRAFT", note, actor);
        return versionId;
    }

    /** Autosave: replaces the draft's body when {@code editVersion} is still current. */
    @Transactional
    public Version saveDraft(UUID documentId, int editVersion, JsonNode body, UUID actor) {
        return saveDraft(documentId, editVersion, body, List.of(), null, actor);
    }

    /**
     * Autosave, also recording AI output the editor inserted ({@code generationRequestIds}). Each request is read
     * back from knowledge-service with the admin's token and must have succeeded for this topic; its provenance is
     * added to the draft.
     */
    @Transactional
    public Version saveDraft(UUID documentId, int editVersion, JsonNode body, List<UUID> generationRequestIds,
                             String bearer, UUID actor) {
        UUID topicId = jdbc.sql("SELECT section_topic_id FROM content_document WHERE id = :d").param("d", documentId)
                .query(UUID.class).optional()
                .orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "Document not found."));
        TopicInfo topic = topic(topicId);
        record Draft(UUID id, int editVersion) {
        }
        Draft draft = jdbc.sql("""
                        SELECT id, edit_version FROM document_version
                         WHERE document_id = :d AND status = 'DRAFT' FOR UPDATE""")
                .param("d", documentId).query((rs, i) -> new Draft(rs.getObject(1, UUID.class), rs.getInt(2)))
                .optional()
                .orElseThrow(() -> new ApiException(ProblemCode.CONFLICT, "This draft is no longer open."));
        if (draft.editVersion() != editVersion) {
            throw new ApiException(ProblemCode.CONFLICT,
                    "Someone else saved this draft since you opened it. Reload to see their changes.",
                    Map.of("currentEditVersion", draft.editVersion()));
        }
        if (body == null || json.writeValueAsString(body).getBytes(StandardCharsets.UTF_8).length > LessonBody.MAX_BYTES) {
            throw invalid(List.of(new LessonBody.Problem("", "This lesson is larger than 512 KB; split it into more "
                    + "topics.")));
        }
        Checked checked = check(topic, body);
        if (!checked.result().valid()) {
            throw invalid(checked.result().problems());
        }
        jdbc.sql("""
                UPDATE document_version
                   SET body = CAST(:body AS jsonb), body_text = :text, media_keys = :keys,
                       validation_status = :status, validation_report = CAST(:report AS jsonb),
                       edit_version = edit_version + 1, updated_by = :actor, updated_at = now()
                 WHERE id = :id""")
                .param("id", draft.id()).param("body", json.writeValueAsString(checked.result().body()))
                .param("text", checked.result().text())
                .param("keys", checked.result().mediaKeys().toArray(String[]::new))
                .param("status", checked.status()).param("report", json.writeValueAsString(checked.report()))
                .param("actor", actor).update();
        Version saved = versionById(draft.id());
        List<UUID> fresh = generationRequestIds == null ? List.of() : generationRequestIds.stream().distinct()
                .filter(id -> !saved.generationRequestIds().contains(id)).toList();
        if (!fresh.isEmpty()) {
            if (fresh.size() > 20) {
                throw new ApiException(ProblemCode.VALIDATION_FAILED, "Record at most 20 AI outputs at once.");
            }
            List<Generated> gens = fresh.stream().map(id -> generated(bearer, id, topic)).toList();
            addProvenance(saved, gens, "MIXED", actor);
            return versionById(draft.id());
        }
        // a person saved it: output that came only from AI is now edited
        if ("AI".equals(saved.sourceType())) {
            jdbc.sql("UPDATE document_version SET source_type = 'MIXED' WHERE id = :id").param("id", draft.id()).update();
            return versionById(draft.id());
        }
        return saved;
    }

    // --- AI output (Learning Phase 8) -------------------------------------------------------------------------------

    /** A successful generation request, as knowledge-service describes it. */
    record Generated(UUID requestId, JsonNode doc, List<String> citations, Map<String, Object> promptRef,
                     Map<String, Object> modelRef, BigDecimal cost, String packageVersion) {
    }

    /**
     * Puts a generation's output into the topic's lesson: {@code NEW_DRAFT} opens a draft holding it (there must be
     * none open), {@code APPEND} adds it after the draft's content (If-Match: the draft's edit version). Either way it
     * is checked like any save and stays a draft; publishing needs review.
     */
    @Transactional
    public TopicDocument useGenerated(UUID topicId, UUID requestId, String mode, Integer editVersion, String bearer,
                                      UUID actor) {
        TopicInfo topic = lockTopic(topicId);
        Generated g = generated(bearer, requestId, topic);
        if ("NEW_DRAFT".equals(mode)) {
            UUID documentId = documentOf(topicId).orElseGet(() -> {
                UUID id = UuidV7.generate();
                jdbc.sql("""
                        INSERT INTO content_document (id, section_topic_id, category_id, created_by)
                        VALUES (:id, :t, :c, :actor)""")
                        .param("id", id).param("t", topicId).param("c", topic.categoryId()).param("actor", actor).update();
                return id;
            });
            Checked checked = check(topic, g.doc());
            if (!checked.result().valid()) {
                throw invalid(checked.result().problems());
            }
            UUID versionId = openDraft(documentId, topic, g.doc(), null, "AI",
                    "From AI: " + g.promptRef().get("promptName") + ", version " + g.promptRef().get("promptVersion"),
                    actor);
            addProvenance(versionById(versionId), List.of(g), "AI", actor);
        } else if ("APPEND".equals(mode)) {
            UUID documentId = documentOf(topicId)
                    .orElseThrow(() -> new ApiException(ProblemCode.CONFLICT, "This topic has no draft to add to."));
            Version draft = draftRow(documentId).map(this::versionById)
                    .orElseThrow(() -> new ApiException(ProblemCode.CONFLICT, "This topic has no draft to add to."));
            if (editVersion == null || editVersion != draft.editVersion()) {
                throw new ApiException(ProblemCode.CONFLICT,
                        "The draft changed since you opened it. Reload, then add the output again.",
                        Map.of("currentEditVersion", draft.editVersion()));
            }
            tools.jackson.databind.node.ObjectNode merged = json.createObjectNode().put("type", "doc");
            tools.jackson.databind.node.ArrayNode content = merged.putArray("content");
            boolean hadContent = !LessonBody.check(draft.body(), java.util.Set.copyOf(topic.allowedBlocks())).empty();
            if (hadContent) {
                draft.body().path("content").forEach(content::add);
            }
            g.doc().path("content").forEach(content::add);
            Version saved = saveDraft(documentId, draft.editVersion(), merged, actor);
            addProvenance(saved, List.of(g), hadContent || !"MANUAL".equals(draft.sourceType()) ? "MIXED" : "AI", actor);
        } else {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "Choose NEW_DRAFT or APPEND.");
        }
        return forTopic(topicId);
    }

    /** Reads a generation back and checks it belongs to this topic and succeeded with lesson blocks. */
    private Generated generated(String bearer, UUID requestId, TopicInfo topic) {
        JsonNode r = knowledge.generation(bearer, requestId);
        if (!topic.topicId().toString().equals(r.path("sectionTopicId").asString())
                || !topic.categoryId().toString().equals(r.path("categoryId").asString())) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "That AI output was written for another topic.");
        }
        if (!"SUCCEEDED".equals(r.path("status").asString())) {
            throw new ApiException(ProblemCode.CONFLICT, "That AI output didn’t pass its checks, so it can’t be used.");
        }
        JsonNode doc = r.path("output").path("doc");
        if (!"LESSON_BLOCKS".equals(r.path("outputFormat").asString()) || !doc.isObject()) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "That AI output isn’t lesson text.");
        }
        List<String> citations = new ArrayList<>();
        r.path("output").path("citations").forEach(c -> citations.add(c.asString()));
        Map<String, Object> promptRef = new LinkedHashMap<>();
        promptRef.put("requestId", requestId.toString());
        promptRef.put("promptId", r.path("promptId").asString());
        promptRef.put("promptVersionId", r.path("promptVersionId").asString());
        promptRef.put("promptVersion", r.path("promptVersionNumber").asInt());
        promptRef.put("promptName", r.path("promptName").asString());
        // Learning Phase 11: the AI's note to the reviewer (P01 asks for one); kept with the version, never in the body
        JsonNode note = r.path("output").path("editorialNote");
        if (note.isString() && !note.asString().isBlank()) {
            promptRef.put("editorialNote", note.asString());
        }
        Map<String, Object> modelRef = new LinkedHashMap<>();
        modelRef.put("provider", r.path("provider").asString(null));
        modelRef.put("model", r.path("model").asString(null));
        String pkg = r.path("packageCode").isString() ? r.path("packageCode").asString() + "@"
                + r.path("packageVersion").asString("") : null;
        BigDecimal cost = r.path("costUsd").isNumber() ? r.path("costUsd").decimalValue() : BigDecimal.ZERO;
        return new Generated(requestId, doc, citations, promptRef, modelRef, cost, pkg);
    }

    /** Adds generations to a draft's provenance (each once) and sets where its content came from. */
    private void addProvenance(Version v, List<Generated> gens, String sourceType, UUID actor) {
        List<UUID> ids = new ArrayList<>(v.generationRequestIds());
        List<Object> prompts = new ArrayList<>();
        v.promptRefs().forEach(prompts::add);
        List<Object> models = new ArrayList<>();
        v.modelRefs().forEach(models::add);
        Set<String> knowledgeIds = new LinkedHashSet<>(v.knowledgeIds());
        BigDecimal cost = v.costUsd();
        String pkg = v.packageVersion();
        for (Generated g : gens) {
            if (ids.contains(g.requestId())) {
                continue;
            }
            ids.add(g.requestId());
            prompts.add(g.promptRef());
            if (models.stream().noneMatch(m -> json.valueToTree(m).equals(json.valueToTree(g.modelRef())))) {
                models.add(g.modelRef());
            }
            knowledgeIds.addAll(g.citations());
            cost = cost.add(g.cost());
            pkg = g.packageVersion() != null ? g.packageVersion() : pkg;
        }
        jdbc.sql("""
                UPDATE document_version
                   SET generation_request_ids = :ids, prompt_refs = CAST(:prompts AS jsonb),
                       model_refs = CAST(:models AS jsonb), knowledge_ids = :knowledge, cost_usd = :cost,
                       package_version = :pkg, source_type = :source
                 WHERE id = :id AND status = 'DRAFT'""")
                .param("id", v.id()).param("ids", ids.toArray(UUID[]::new))
                .param("prompts", json.writeValueAsString(prompts)).param("models", json.writeValueAsString(models))
                .param("knowledge", knowledgeIds.toArray(String[]::new)).param("cost", cost).param("pkg", pkg)
                .param("source", sourceType).update();
        audit.record(actor, "LESSON_AI_OUTPUT_USED", "LESSON_VERSION", v.id(), Map.of("requests",
                gens.stream().map(g -> g.requestId().toString()).toList(), "version", v.number()));
    }

    @Transactional
    public void discardDraft(UUID documentId, UUID actor) {
        record Draft(UUID id, int number) {
        }
        Draft draft = jdbc.sql("SELECT id, number FROM document_version WHERE document_id = :d AND status = 'DRAFT' FOR UPDATE")
                .param("d", documentId).query((rs, i) -> new Draft(rs.getObject(1, UUID.class), rs.getInt(2)))
                .optional().orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "There is no draft to discard."));
        event(documentId, draft.id(), draft.number(), "DRAFT_DISCARDED", "DRAFT", null, null, actor);
        jdbc.sql("DELETE FROM document_version WHERE id = :id").param("id", draft.id()).update();
    }

    // --- rules used elsewhere ---------------------------------------------------------------------------------------

    /** Versions under a topic that have left DRAFT (reviewed, published, …); such a topic can't simply be deleted. */
    public int lockedVersionsOfTopic(UUID topicId) {
        return jdbc.sql("""
                        SELECT count(*) FROM document_version v JOIN content_document d ON d.id = v.document_id
                         WHERE d.section_topic_id = :t AND v.status <> 'DRAFT'""")
                .param("t", topicId).query(Integer.class).single();
    }

    /** The same, for every topic on an item and the items below it. */
    public int lockedVersionsUnderNode(UUID nodeId) {
        return jdbc.sql("""
                        WITH RECURSIVE sub AS (SELECT id FROM learning_node WHERE id = :n
                                               UNION ALL SELECT c.id FROM learning_node c JOIN sub ON c.parent_id = sub.id)
                        SELECT count(*) FROM document_version v
                          JOIN content_document d ON d.id = v.document_id
                          JOIN section_topic t ON t.id = d.section_topic_id
                         WHERE t.node_id IN (SELECT id FROM sub) AND v.status <> 'DRAFT'""")
                .param("n", nodeId).query(Integer.class).single();
    }

    // --- used by review and publishing (Phase 9) ----------------------------------------------------------------------

    /** The topic a document belongs to. */
    TopicInfo topicOfDocument(UUID documentId) {
        UUID topicId = jdbc.sql("SELECT section_topic_id FROM content_document WHERE id = :d").param("d", documentId)
                .query(UUID.class).optional()
                .orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "Document not found."));
        return topic(topicId);
    }

    /**
     * Checks a draft again just before it goes to review (its section or its media may have changed since it was
     * saved) and stores the result. Returns the problems and warnings.
     */
    List<Check> recheckDraft(Version draft, TopicInfo topic) {
        Checked checked = check(topic, draft.body());
        List<Check> report = new ArrayList<>(checked.report());
        if (checked.result().valid() && checked.result().empty()) {
            report.add(0, new Check("ERROR", "EMPTY", "This lesson has no content yet; write something before sending "
                    + "it for review.", null));
        }
        jdbc.sql("""
                UPDATE document_version SET validation_status = :status, validation_report = CAST(:report AS jsonb)
                 WHERE id = :id AND status = 'DRAFT'""")
                .param("id", draft.id()).param("status", checked.status())
                .param("report", json.writeValueAsString(checked.report())).update();
        return report;
    }

    Version versionOf(UUID id) {
        return versionById(id);
    }

    void recordEvent(UUID documentId, Version v, String action, String from, String to, String note, UUID actor) {
        event(documentId, v.id(), v.number(), action, from, to, note, actor);
    }

    // --- checks -----------------------------------------------------------------------------------------------------

    private record Checked(LessonBody.Result result, String status, List<Check> report) {
    }

    /** Structure (refused when wrong), media of this category of the right kind, then warnings. */
    private Checked check(TopicInfo topic, JsonNode body) {
        LessonBody.Result r = LessonBody.check(body, Set.copyOf(topic.allowedBlocks()));
        List<LessonBody.Problem> problems = new ArrayList<>(r.problems());
        List<Check> warnings = new ArrayList<>();
        Map<String, LessonMediaService.Media> found = media.byKeys(topic.categoryId(), r.mediaKeys());
        for (String key : r.imageKeys()) {
            LessonMediaService.Media m = found.get(key);
            if (m == null || "application/pdf".equals(m.contentType())) {
                problems.add(new LessonBody.Problem("", "An image (" + key + ") isn’t in this category’s media."));
            }
        }
        for (String key : r.downloadKeys()) {
            LessonMediaService.Media m = found.get(key);
            if (m == null || !"application/pdf".equals(m.contentType())) {
                problems.add(new LessonBody.Problem("", "A download (" + key + ") isn’t a PDF in this category’s media."));
            }
        }
        if (!problems.isEmpty()) {
            List<Check> report = problems.stream().map(p -> new Check("ERROR", "BODY_INVALID", p.message(), p.path()))
                    .toList();
            return new Checked(new LessonBody.Result(r.body(), r.text(), r.imageKeys(), r.downloadKeys(),
                    List.copyOf(problems), r.empty()), "FAILED", report);
        }
        if (r.empty()) {
            warnings.add(new Check("WARNING", "EMPTY", "This lesson has no content yet.", null));
        }
        for (LessonMediaService.Media m : found.values()) {
            String name = m.fileName() != null ? m.fileName() : m.altText() != null ? m.altText() : m.key();
            if ("UNKNOWN".equals(m.rightsStatus())) {
                warnings.add(new Check("WARNING", "MEDIA_RIGHTS_UNKNOWN", "“" + name + "” has unknown rights; it "
                        + "can’t be published until they are recorded in Media.", m.key()));
            }
            if (!"CHECKED".equals(m.reviewStatus())) {
                warnings.add(new Check("WARNING", "MEDIA_UNCHECKED", "“" + name + "” hasn’t been checked; mark it "
                        + "checked in Media before publishing.", m.key()));
            }
        }
        return new Checked(r, warnings.isEmpty() ? "PASSED" : "WARNINGS", warnings);
    }

    private static ApiException invalid(List<LessonBody.Problem> problems) {
        return new ApiException(ProblemCode.VALIDATION_FAILED,
                problems.size() == 1 ? problems.get(0).message() : "This lesson has " + problems.size()
                        + " problems; it wasn’t saved.",
                Map.of("bodyProblems", problems));
    }

    // --- rows -------------------------------------------------------------------------------------------------------

    private TopicInfo topic(UUID topicId) {
        return jdbc.sql(TOPIC + " WHERE t.id = :t").param("t", topicId).query(this::topicRow).optional()
                .orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "Topic not found."));
    }

    /** Locks the topic's category row, as other changes to its tree do, so a draft and a delete don't cross. */
    private TopicInfo lockTopic(UUID topicId) {
        TopicInfo topic = topic(topicId);
        jdbc.sql("SELECT category_id FROM category_learning WHERE category_id = :c FOR UPDATE")
                .param("c", topic.categoryId()).query(UUID.class).single();
        return topic(topicId);
    }

    private static final String TOPIC = """
            SELECT t.id, t.title, t.description, t.node_id, n.title AS node_title, n.external_id, t.section_id,
                   s.key AS section_key, s.name AS section_name, t.category_id, s.content_types
              FROM section_topic t
              JOIN learning_node n ON n.id = t.node_id
              JOIN section_definition s ON s.id = t.section_id""";

    private TopicInfo topicRow(ResultSet rs, int i) throws SQLException {
        return new TopicInfo(rs.getObject("id", UUID.class), rs.getString("title"), rs.getString("description"),
                rs.getObject("node_id", UUID.class), rs.getString("node_title"), rs.getString("external_id"),
                rs.getObject("section_id", UUID.class), rs.getString("section_key"), rs.getString("section_name"),
                rs.getObject("category_id", UUID.class),
                List.of((String[]) rs.getArray("content_types").getArray()));
    }

    private Optional<UUID> documentOf(UUID topicId) {
        return jdbc.sql("SELECT id FROM content_document WHERE section_topic_id = :t").param("t", topicId)
                .query(UUID.class).optional();
    }

    /** A new draft waits for the version in progress (a draft, or one in review or approved). */
    private void refuseWhileInProgress(UUID documentId) {
        String status = jdbc.sql("""
                        SELECT status FROM document_version
                         WHERE document_id = :d AND status IN ('DRAFT', 'IN_REVIEW', 'APPROVED')""")
                .param("d", documentId).query(String.class).optional().orElse(null);
        if ("DRAFT".equals(status)) {
            throw new ApiException(ProblemCode.CONFLICT, "This topic already has a draft. Open it, or discard it first.");
        }
        if (status != null) {
            throw new ApiException(ProblemCode.CONFLICT, "IN_REVIEW".equals(status)
                    ? "This topic has a version in review. It must be approved and published, sent back or rejected "
                            + "before a new draft starts."
                    : "This topic has an approved version waiting to be published. Publish it first, then start a new "
                            + "draft.");
        }
    }

    private Optional<UUID> draftRow(UUID documentId) {
        return jdbc.sql("SELECT id FROM document_version WHERE document_id = :d AND status = 'DRAFT'")
                .param("d", documentId).query(UUID.class).optional();
    }

    private Document document(UUID documentId) {
        List<VersionHeader> versions = jdbc.sql("""
                        SELECT id, number, status, source_type, validation_status, generation_request_ids, updated_by,
                               updated_at, created_at
                          FROM document_version WHERE document_id = :d ORDER BY number DESC""")
                .param("d", documentId)
                .query((rs, i) -> new VersionHeader(rs.getObject("id", UUID.class), rs.getInt("number"),
                        rs.getString("status"), rs.getString("source_type"), rs.getString("validation_status"),
                        uuids(rs.getArray("generation_request_ids")), rs.getObject("updated_by", UUID.class),
                        rs.getObject("updated_at", OffsetDateTime.class), rs.getObject("created_at", OffsetDateTime.class)))
                .list();
        Version draft = draftRow(documentId).map(this::versionById).orElse(null);
        Version pending = versions.stream().filter(v -> "IN_REVIEW".equals(v.status()) || "APPROVED".equals(v.status()))
                .findFirst().map(v -> versionById(v.id())).orElse(null);
        VersionHeader published = versions.stream().filter(v -> "PUBLISHED".equals(v.status())).findFirst().orElse(null);
        List<Event> events = jdbc.sql("""
                        SELECT id, version_number, action, from_status, to_status, note, actor_id, created_at
                          FROM version_event WHERE document_id = :d ORDER BY created_at DESC, id DESC LIMIT 50""")
                .param("d", documentId)
                .query((rs, i) -> new Event(rs.getObject("id", UUID.class), rs.getInt("version_number"),
                        rs.getString("action"), rs.getString("from_status"), rs.getString("to_status"),
                        rs.getString("note"), rs.getObject("actor_id", UUID.class),
                        rs.getObject("created_at", OffsetDateTime.class)))
                .list();
        return new Document(documentId, draft, pending, published, versions, events);
    }

    public Version version(UUID documentId, int number) {
        return jdbc.sql(VERSION + " WHERE v.document_id = :d AND v.number = :n").param("d", documentId)
                .param("n", number).query(this::versionRow).optional()
                .orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "Version not found."));
    }

    private Version versionById(UUID id) {
        return jdbc.sql(VERSION + " WHERE v.id = :id").param("id", id).query(this::versionRow).single();
    }

    private static final String VERSION = """
            SELECT v.*, b.number AS base_number FROM document_version v
              LEFT JOIN document_version b ON b.id = v.base_version_id""";

    private Version versionRow(ResultSet rs, int i) throws SQLException {
        String text = rs.getString("body_text");
        int words = text == null || text.isBlank() ? 0 : text.strip().split("\\s+").length;
        return new Version(rs.getObject("id", UUID.class), rs.getInt("number"), rs.getString("status"),
                json.readTree(rs.getString("body")), rs.getString("source_type"), rs.getString("validation_status"),
                List.of(json.readValue(rs.getString("validation_report"), Check[].class)),
                rs.getInt("edit_version"), (Integer) rs.getObject("base_number"),
                LessonMediaService.strings(rs.getArray("media_keys")), words, uuids(rs.getArray("generation_request_ids")),
                json.readTree(rs.getString("prompt_refs")), json.readTree(rs.getString("model_refs")),
                LessonMediaService.strings(rs.getArray("knowledge_ids")), rs.getString("package_version"),
                rs.getBigDecimal("cost_usd"), rs.getObject("updated_by", UUID.class),
                rs.getObject("updated_at", OffsetDateTime.class), rs.getObject("created_at", OffsetDateTime.class));
    }

    private static List<UUID> uuids(java.sql.Array array) throws SQLException {
        return array == null ? List.of() : List.of((UUID[]) array.getArray());
    }

    private void event(UUID documentId, UUID versionId, int number, String action, String from, String to,
                       String note, UUID actor) {
        jdbc.sql("""
                INSERT INTO version_event (id, document_id, version_id, version_number, action, from_status, to_status,
                                           note, actor_id)
                VALUES (:id, :d, :v, :n, :action, :from, :to, :note, :actor)""")
                .param("id", UuidV7.generate()).param("d", documentId).param("v", versionId).param("n", number)
                .param("action", action).param("from", from).param("to", to).param("note", note)
                .param("actor", actor).update();
    }
}
