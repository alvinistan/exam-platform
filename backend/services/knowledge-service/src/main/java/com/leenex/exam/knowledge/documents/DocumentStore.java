package com.leenex.exam.knowledge.documents;

import com.leenex.exam.knowledge.materials.FileType;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

/** Database access for reading results: version processing state, page text and sections. */
@Repository
public class DocumentStore {

    /** The parts of a version the reader needs. */
    public record VersionRef(UUID versionId, UUID materialId, int versionNo, String storageKey, FileType fileType,
            boolean current) {
    }

    private final JdbcClient jdbc;
    private final JsonMapper json;

    public DocumentStore(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public Optional<VersionRef> version(UUID versionId) {
        return jdbc.sql("""
                        SELECT v.id, v.material_id, v.version_no, v.storage_key, v.file_type,
                               (m.current_version_no = v.version_no) AS current
                          FROM material_version v JOIN material m ON m.id = v.material_id
                         WHERE v.id = :id""")
                .param("id", versionId)
                .query((rs, n) -> new VersionRef(rs.getObject("id", UUID.class), rs.getObject("material_id", UUID.class),
                        rs.getInt("version_no"), rs.getString("storage_key"), FileType.valueOf(rs.getString("file_type")),
                        rs.getBoolean("current")))
                .optional();
    }

    /** Marks a version as waiting to be read and returns the run number (1 for the first reading). */
    public int markQueued(UUID versionId) {
        return jdbc.sql("""
                        UPDATE material_version
                           SET processing_status = 'QUEUED', processing_error = NULL, processing_runs = processing_runs + 1
                         WHERE id = :id
                        RETURNING processing_runs""")
                .param("id", versionId)
                .query(Integer.class).single();
    }

    public void markProcessing(UUID versionId) {
        jdbc.sql("UPDATE material_version SET processing_status = 'PROCESSING', processing_error = NULL WHERE id = :id")
                .param("id", versionId).update();
    }

    public void markFailed(UUID versionId, String message) {
        jdbc.sql("UPDATE material_version SET processing_status = 'FAILED', processing_error = :msg WHERE id = :id")
                .param("id", versionId).param("msg", message == null ? "Reading failed." : message)
                .update();
    }

    /**
     * Replaces everything read from a version with a new result, in one transaction (the caller's). Sections get
     * parents (each one sits under the nearest earlier section of a higher level) and an end page (the page before
     * the next section of the same or higher level).
     */
    public void saveResult(UUID versionId, ExtractedDocument doc) {
        jdbc.sql("DELETE FROM document_section WHERE version_id = :id").param("id", versionId).update();
        jdbc.sql("DELETE FROM document_page WHERE version_id = :id").param("id", versionId).update();
        for (ExtractedDocument.Page p : doc.pages()) {
            jdbc.sql("""
                            INSERT INTO document_page (version_id, page_no, text, char_count, ocr)
                            VALUES (:v, :n, :text, :chars, :ocr)""")
                    .param("v", versionId).param("n", p.pageNo()).param("text", p.text())
                    .param("chars", p.text().length()).param("ocr", p.ocr())
                    .update();
        }
        int pageCount = doc.pages().size();
        List<ExtractedDocument.Section> found = doc.sections();
        record Placed(UUID id, int level, SectionRoles.Skip skip) {
        }
        Deque<Placed> open = new ArrayDeque<>();
        for (int i = 0; i < found.size(); i++) {
            ExtractedDocument.Section s = found.get(i);
            while (!open.isEmpty() && open.peek().level() >= s.level()) {
                open.pop();
            }
            UUID parent = open.isEmpty() ? null : open.peek().id();
            Integer from = s.pageFrom() == null ? null : Math.min(Math.max(s.pageFrom(), 1), Math.max(pageCount, 1));
            Integer to = from == null ? null : endPage(found, i, from, pageCount);
            UUID id = UUID.randomUUID();
            // Left out with its parent (a preface's sub-parts), or by its own title (Review Questions, Index …).
            SectionRoles.Skip skip = open.isEmpty() || open.peek().skip() == null ? SectionRoles.classify(s.title())
                    : open.peek().skip();
            jdbc.sql("""
                            INSERT INTO document_section (id, version_id, parent_id, position, level, title, original_title,
                                                          page_from, page_to, origin, review_status, skip_reason)
                            VALUES (:id, :v, :parent, :pos, :level, :title, :title, :from, :to, :origin, :status, :skip)""")
                    .param("id", id).param("v", versionId).param("parent", parent).param("pos", i)
                    .param("level", s.level()).param("title", s.title()).param("from", from).param("to", to)
                    .param("origin", s.origin()).param("status", skip == null ? "PROPOSED" : "REJECTED")
                    .param("skip", skip == null ? null : skip.name())
                    .update();
            open.push(new Placed(id, s.level(), skip));
        }
        int textPages = (int) doc.pages().stream().filter(p -> !p.text().isEmpty()).count();
        jdbc.sql("""
                        UPDATE material_version
                           SET processing_status = 'COMPLETED', processing_error = NULL, page_count = :pages,
                               text_page_count = :text, ocr_page_count = :ocr, unread_page_count = :unread,
                               warnings = CAST(:warnings AS jsonb), processed_at = now()
                         WHERE id = :id""")
                .param("id", versionId).param("pages", pageCount).param("text", textPages)
                .param("ocr", doc.ocrPages()).param("unread", doc.unreadPages())
                .param("warnings", json.writeValueAsString(doc.warnings()))
                .update();
    }

    private static int endPage(List<ExtractedDocument.Section> found, int i, int from, int pageCount) {
        int level = found.get(i).level();
        for (int j = i + 1; j < found.size(); j++) {
            ExtractedDocument.Section next = found.get(j);
            if (next.level() <= level && next.pageFrom() != null) {
                return Math.max(from, next.pageFrom() - 1);
            }
        }
        return Math.max(from, pageCount);
    }

    // ---- reading results back ----

    public List<DocumentSection> sections(UUID versionId) {
        return jdbc.sql("SELECT * FROM document_section WHERE version_id = :v ORDER BY position, created_at")
                .param("v", versionId).query(DocumentStore::section).list();
    }

    public Optional<DocumentSection> section(UUID id) {
        return jdbc.sql("SELECT * FROM document_section WHERE id = :id").param("id", id)
                .query(DocumentStore::section).optional();
    }

    public record PageText(int pageNo, String text, int charCount, boolean ocr) {
    }

    public Optional<PageText> page(UUID versionId, int pageNo) {
        return jdbc.sql("SELECT * FROM document_page WHERE version_id = :v AND page_no = :n")
                .param("v", versionId).param("n", pageNo)
                .query((rs, n) -> new PageText(rs.getInt("page_no"), rs.getString("text"), rs.getInt("char_count"),
                        rs.getBoolean("ocr")))
                .optional();
    }

    /** Warnings stored for a version (a JSON array of strings). */
    public List<String> warnings(UUID versionId) {
        String raw = jdbc.sql("SELECT warnings::text FROM material_version WHERE id = :id").param("id", versionId)
                .query(String.class).optional().orElse("[]");
        List<String> out = new ArrayList<>();
        json.readTree(raw).forEach(n -> out.add(n.asString()));
        return out;
    }

    // ---- review changes ----

    public record SectionChange(String title, int level, UUID parentId, Integer pageFrom, Integer pageTo,
            DocumentSection.Review reviewStatus) {
    }

    /** False when the version didn't match (someone else changed it first). */
    public boolean updateSection(UUID id, int version, SectionChange c, UUID by) {
        return jdbc.sql("""
                        UPDATE document_section
                           SET title = :title, level = :level, parent_id = :parent, page_from = :from, page_to = :to,
                               review_status = :status, reviewed_by = :by, reviewed_at = now(), skip_reason = NULL,
                               version = version + 1, updated_at = now()
                         WHERE id = :id AND version = :version""")
                .param("id", id).param("version", version).param("title", c.title()).param("level", c.level())
                .param("parent", c.parentId()).param("from", c.pageFrom()).param("to", c.pageTo())
                .param("status", c.reviewStatus().name()).param("by", by)
                .update() == 1;
    }

    /** Adds a section an admin typed in, placed right after {@code afterPosition} (or at the end). */
    public UUID insertManual(UUID versionId, SectionChange c, Integer afterPosition, UUID by) {
        int position;
        if (afterPosition == null) {
            position = jdbc.sql("SELECT coalesce(max(position), -1) + 1 FROM document_section WHERE version_id = :v")
                    .param("v", versionId).query(Integer.class).single();
        } else {
            position = afterPosition + 1;
            jdbc.sql("UPDATE document_section SET position = position + 1 WHERE version_id = :v AND position >= :p")
                    .param("v", versionId).param("p", position).update();
        }
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO document_section (id, version_id, parent_id, position, level, title, page_from, page_to,
                                                      origin, review_status, reviewed_by, reviewed_at)
                        VALUES (:id, :v, :parent, :pos, :level, :title, :from, :to, 'MANUAL', 'APPROVED', :by, now())""")
                .param("id", id).param("v", versionId).param("parent", c.parentId()).param("pos", position)
                .param("level", c.level()).param("title", c.title()).param("from", c.pageFrom()).param("to", c.pageTo())
                .param("by", by)
                .update();
        return id;
    }

    /** Folds {@code source} into {@code target}: its children move under the target, and it stops counting. */
    public void merge(UUID source, UUID target, UUID by) {
        jdbc.sql("UPDATE document_section SET parent_id = :t, updated_at = now() WHERE parent_id = :s")
                .param("s", source).param("t", target).update();
        jdbc.sql("""
                        UPDATE document_section
                           SET review_status = 'MERGED', merged_into = :t, reviewed_by = :by, reviewed_at = now(),
                               version = version + 1, updated_at = now()
                         WHERE id = :s""")
                .param("s", source).param("t", target).param("by", by).update();
        // The target now covers the pages of both.
        jdbc.sql("""
                        UPDATE document_section t
                           SET page_from = CASE WHEN s.page_from IS NULL THEN t.page_from
                                                WHEN t.page_from IS NULL THEN s.page_from
                                                ELSE least(t.page_from, s.page_from) END,
                               page_to = CASE WHEN s.page_to IS NULL THEN t.page_to
                                              WHEN t.page_to IS NULL THEN s.page_to
                                              ELSE greatest(t.page_to, s.page_to) END,
                               version = t.version + 1, updated_at = now()
                          FROM document_section s
                         WHERE t.id = :t AND s.id = :s""")
                .param("s", source).param("t", target).update();
    }

    /** Approves every PROPOSED section of a version; returns how many. */
    public int approveAllProposed(UUID versionId, UUID by) {
        return jdbc.sql("""
                        UPDATE document_section
                           SET review_status = 'APPROVED', reviewed_by = :by, reviewed_at = now(),
                               version = version + 1, updated_at = now()
                         WHERE version_id = :v AND review_status = 'PROPOSED'""")
                .param("v", versionId).param("by", by).update();
    }

    public record ReviewCounts(int proposed, int approved, int rejected, int merged) {
        public int total() {
            return proposed + approved + rejected + merged;
        }
    }

    public ReviewCounts counts(UUID versionId) {
        return jdbc.sql("""
                        SELECT count(*) FILTER (WHERE review_status = 'PROPOSED') AS proposed,
                               count(*) FILTER (WHERE review_status = 'APPROVED') AS approved,
                               count(*) FILTER (WHERE review_status = 'REJECTED') AS rejected,
                               count(*) FILTER (WHERE review_status = 'MERGED') AS merged
                          FROM document_section WHERE version_id = :v""")
                .param("v", versionId)
                .query((rs, n) -> new ReviewCounts(rs.getInt("proposed"), rs.getInt("approved"), rs.getInt("rejected"),
                        rs.getInt("merged")))
                .single();
    }

    private static DocumentSection section(ResultSet rs, int n) throws SQLException {
        return new DocumentSection(
                rs.getObject("id", UUID.class), rs.getObject("version_id", UUID.class),
                rs.getObject("parent_id", UUID.class), rs.getInt("position"), rs.getInt("level"), rs.getString("title"),
                rs.getString("original_title"), (Integer) rs.getObject("page_from"), (Integer) rs.getObject("page_to"),
                DocumentSection.Origin.valueOf(rs.getString("origin")),
                DocumentSection.Review.valueOf(rs.getString("review_status")), rs.getObject("merged_into", UUID.class),
                rs.getObject("reviewed_by", UUID.class), instant(rs, "reviewed_at"), rs.getInt("version"),
                rs.getString("skip_reason") == null ? null : SectionRoles.Skip.valueOf(rs.getString("skip_reason")));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime t = rs.getObject(column, OffsetDateTime.class);
        return t == null ? null : t.toInstant();
    }
}
