package com.leenex.exam.knowledge.materials;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

/** Database access for curricula, materials and their file versions. Updates are guarded by the row version. */
@Repository
public class MaterialStore {

    private static final String CURRICULUM_SELECT = """
            SELECT c.*, (SELECT count(*) FROM material m WHERE m.curriculum_id = c.id AND m.status = 'ACTIVE') AS material_count
              FROM curriculum c""";

    private static final String MATERIAL_SELECT = """
            SELECT m.*, v.id AS v_id, v.version_no AS v_version_no, v.storage_key AS v_storage_key,
                   v.original_filename AS v_original_filename, v.file_type AS v_file_type, v.size_bytes AS v_size_bytes,
                   v.sha256 AS v_sha256, v.processing_status AS v_processing_status,
                   v.processing_error AS v_processing_error, v.uploaded_by AS v_uploaded_by, v.uploaded_at AS v_uploaded_at,
                   v.page_count AS v_page_count, v.text_page_count AS v_text_page_count,
                   v.ocr_page_count AS v_ocr_page_count, v.unread_page_count AS v_unread_page_count,
                   v.warnings::text AS v_warnings, v.processing_runs AS v_processing_runs,
                   v.processed_at AS v_processed_at
              FROM material m
              JOIN material_version v ON v.material_id = m.id AND v.version_no = m.current_version_no""";

    /** The material filters; null (or an empty list of types) means "any". */
    public record MaterialFilter(UUID curriculumId, UUID categoryId, java.util.List<Material.Type> types,
            Material.Status status, Material.Approval approval, String titleContains) {
    }

    private final JdbcClient jdbc;

    public MaterialStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    // ---- curricula ----

    /** All curricula, or those of one category when {@code categoryId} is given. */
    public List<Curriculum> curricula(boolean includeArchived, UUID categoryId) {
        return jdbc.sql(CURRICULUM_SELECT + "\n" + """
                         WHERE (:all OR c.status = 'ACTIVE') AND (CAST(:category AS uuid) IS NULL OR c.category_id = :category)
                         ORDER BY lower(c.board), lower(c.level), lower(c.subject), lower(coalesce(c.subject_code, ''))""")
                .param("all", includeArchived).param("category", categoryId)
                .query(MaterialStore::curriculum).list();
    }

    public Optional<Curriculum> curriculum(UUID id) {
        return jdbc.sql(CURRICULUM_SELECT + " WHERE c.id = :id").param("id", id)
                .query(MaterialStore::curriculum).optional();
    }

    /** True when another curriculum has the same board, level, subject and code (ignoring case and spaces). */
    public boolean curriculumExists(String board, String level, String subject, String code, UUID exceptId) {
        return jdbc.sql("""
                        SELECT EXISTS (SELECT 1 FROM curriculum
                         WHERE lower(btrim(board)) = lower(btrim(:board)) AND lower(btrim(level)) = lower(btrim(:level))
                           AND lower(btrim(subject)) = lower(btrim(:subject))
                           AND lower(coalesce(btrim(subject_code), '')) = lower(coalesce(btrim(CAST(:code AS text)), ''))
                           AND (CAST(:except AS uuid) IS NULL OR id <> :except))""")
                .param("board", board).param("level", level).param("subject", subject).param("code", code)
                .param("except", exceptId)
                .query(Boolean.class).single();
    }

    public void insertCurriculum(UUID id, String board, String level, String subject, String code, UUID categoryId,
            UUID by) {
        jdbc.sql("""
                        INSERT INTO curriculum (id, board, level, subject, subject_code, category_id, created_by)
                        VALUES (:id, :board, :level, :subject, :code, :category, :by)""")
                .param("id", id).param("board", board).param("level", level).param("subject", subject)
                .param("code", code).param("category", categoryId).param("by", by)
                .update();
    }

    /** False when the version didn't match (someone else saved first). */
    public boolean updateCurriculum(UUID id, int version, String board, String level, String subject, String code,
            UUID categoryId) {
        return jdbc.sql("""
                        UPDATE curriculum SET board = :board, level = :level, subject = :subject, subject_code = :code,
                               category_id = :category, version = version + 1, updated_at = now()
                         WHERE id = :id AND version = :version""")
                .param("id", id).param("version", version).param("board", board).param("level", level)
                .param("subject", subject).param("code", code).param("category", categoryId)
                .update() == 1;
    }

    public void setCurriculumStatus(UUID id, Curriculum.Status status) {
        jdbc.sql("UPDATE curriculum SET status = :status, version = version + 1, updated_at = now() WHERE id = :id")
                .param("id", id).param("status", status.name())
                .update();
    }

    // ---- materials ----

    public List<Material> materials(MaterialFilter f, int page, int size) {
        return filtered(MATERIAL_SELECT, f)
                .append(" ORDER BY m.updated_at DESC, m.id DESC LIMIT :size OFFSET :offset")
                .run().param("size", size).param("offset", (long) page * size)
                .query(MaterialStore::material).list();
    }

    public long countMaterials(MaterialFilter f) {
        return filtered("SELECT count(*) FROM material m", f).run().query(Long.class).single();
    }

    public Optional<Material> material(UUID id) {
        return jdbc.sql(MATERIAL_SELECT + " WHERE m.id = :id").param("id", id)
                .query(MaterialStore::material).optional()
                .map(m -> m.withVersions(versions(id)));
    }

    public List<MaterialVersion> versions(UUID materialId) {
        return jdbc.sql("SELECT *, warnings::text AS warnings_text FROM material_version WHERE material_id = :id ORDER BY version_no DESC")
                .param("id", materialId)
                .query((rs, n) -> version(rs, "")).list();
    }

    public Optional<MaterialVersion> version(UUID materialId, int versionNo) {
        return jdbc.sql("SELECT *, warnings::text AS warnings_text FROM material_version WHERE material_id = :id AND version_no = :no")
                .param("id", materialId).param("no", versionNo)
                .query((rs, n) -> version(rs, "")).optional();
    }

    /** The material (id and title) that already has a file with this SHA-256, if any. */
    public Optional<DuplicateOf> withSameFile(String sha256) {
        return jdbc.sql("""
                        SELECT m.id, m.title, v.version_no FROM material_version v JOIN material m ON m.id = v.material_id
                         WHERE v.sha256 = :sha ORDER BY v.uploaded_at LIMIT 1""")
                .param("sha", sha256)
                .query((rs, n) -> new DuplicateOf(rs.getObject("id", UUID.class), rs.getString("title"),
                        rs.getInt("version_no")))
                .optional();
    }

    public record DuplicateOf(UUID materialId, String title, int versionNo) {
    }

    public record MaterialFields(UUID curriculumId, String title, Material.Type type, String author, String publisher,
            String edition, Integer publicationYear, String source, String licence, String notes) {
    }

    public void insertMaterial(UUID id, MaterialFields f, UUID by) {
        jdbc.sql("""
                        INSERT INTO material (id, curriculum_id, title, material_type, author, publisher, edition,
                                              publication_year, source, licence, notes, created_by)
                        VALUES (:id, :curriculum, :title, :type, :author, :publisher, :edition, :year, :source,
                                :licence, :notes, :by)""")
                .param("id", id).param("by", by)
                .param("curriculum", f.curriculumId()).param("title", f.title()).param("type", f.type().name())
                .param("author", f.author()).param("publisher", f.publisher()).param("edition", f.edition())
                .param("year", f.publicationYear()).param("source", f.source()).param("licence", f.licence())
                .param("notes", f.notes())
                .update();
    }

    public boolean updateMaterial(UUID id, int version, MaterialFields f) {
        return jdbc.sql("""
                        UPDATE material SET curriculum_id = :curriculum, title = :title, material_type = :type,
                               author = :author, publisher = :publisher, edition = :edition, publication_year = :year,
                               source = :source, licence = :licence, notes = :notes,
                               version = version + 1, updated_at = now()
                         WHERE id = :id AND version = :version""")
                .param("id", id).param("version", version)
                .param("curriculum", f.curriculumId()).param("title", f.title()).param("type", f.type().name())
                .param("author", f.author()).param("publisher", f.publisher()).param("edition", f.edition())
                .param("year", f.publicationYear()).param("source", f.source()).param("licence", f.licence())
                .param("notes", f.notes())
                .update() == 1;
    }

    public void setMaterialStatus(UUID id, Material.Status status) {
        jdbc.sql("UPDATE material SET status = :status, version = version + 1, updated_at = now() WHERE id = :id")
                .param("id", id).param("status", status.name())
                .update();
    }

    /**
     * Adds a file version. A new version becomes current, and the material goes back to PENDING approval: its content
     * changed, so an earlier approval no longer covers it.
     */
    public UUID insertVersion(UUID materialId, int versionNo, String key, String filename, FileType type, long size,
            String sha256, UUID by) {
        UUID versionId = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO material_version (id, material_id, version_no, storage_key, original_filename,
                                                      file_type, size_bytes, sha256, uploaded_by)
                        VALUES (:id, :material, :no, :key, :filename, :type, :size, :sha, :by)""")
                .param("id", versionId).param("material", materialId).param("no", versionNo)
                .param("key", key).param("filename", filename).param("type", type.name()).param("size", size)
                .param("sha", sha256).param("by", by)
                .update();
        jdbc.sql("""
                        UPDATE material SET current_version_no = :no, approval_status = 'PENDING',
                               approved_by = NULL, approved_at = NULL, review_note = NULL,
                               version = version + 1, updated_at = now()
                         WHERE id = :id""")
                .param("id", materialId).param("no", versionNo)
                .update();
        return versionId;
    }

    /** Locks the material row for the rest of the transaction (approval checks, structure changes). */
    public void lock(UUID materialId) {
        jdbc.sql("SELECT id FROM material WHERE id = :id FOR UPDATE").param("id", materialId).query(UUID.class)
                .optional();
    }

    /**
     * Sets the approval state. APPROVED records who and when; REJECTED needs a note; PENDING clears both. The
     * database checks the same rules.
     */
    public void setApproval(UUID materialId, Material.Approval approval, UUID by, String note) {
        jdbc.sql("""
                        UPDATE material
                           SET approval_status = :status,
                               approved_by = CASE WHEN :status = 'APPROVED' THEN CAST(:by AS uuid) END,
                               approved_at = CASE WHEN :status = 'APPROVED' THEN now() END,
                               review_note = CAST(:note AS text),
                               version = version + 1, updated_at = now()
                         WHERE id = :id""")
                .param("id", materialId).param("status", approval.name()).param("by", by).param("note", note)
                .update();
    }

    /** Puts an approved material back to PENDING, because what was approved has changed. */
    public void unapprove(UUID materialId) {
        jdbc.sql("""
                        UPDATE material SET approval_status = 'PENDING', approved_by = NULL, approved_at = NULL,
                               review_note = NULL, version = version + 1, updated_at = now()
                         WHERE id = :id AND approval_status <> 'PENDING'""")
                .param("id", materialId).update();
    }

    /** Locks the material row so two uploads can't both take the same next version number. */
    public int lockNextVersionNo(UUID materialId) {
        return jdbc.sql("""
                        SELECT coalesce((SELECT max(version_no) FROM material_version WHERE material_id = :id), 0) + 1
                          FROM material WHERE id = :id FOR UPDATE""")
                .param("id", materialId)
                .query(Integer.class).single();
    }

    // ---- helpers ----

    /** Builds the WHERE clause for list filters with bound parameters only. */
    private Query filtered(String select, MaterialFilter f) {
        StringBuilder sql = new StringBuilder(select).append(" WHERE true");
        if (f.curriculumId() != null) {
            sql.append(" AND m.curriculum_id = :curriculum");
        }
        if (f.categoryId() != null) {
            sql.append(" AND m.curriculum_id IN (SELECT id FROM curriculum WHERE category_id = :category)");
        }
        if (f.types() != null && !f.types().isEmpty()) {
            sql.append(" AND m.material_type IN (:types)");
        }
        if (f.status() != null) {
            sql.append(" AND m.status = :status");
        }
        if (f.approval() != null) {
            sql.append(" AND m.approval_status = :approval");
        }
        if (f.titleContains() != null) {
            sql.append(" AND (m.title ILIKE :q ESCAPE '\\' OR m.author ILIKE :q ESCAPE '\\'"
                    + " OR m.publisher ILIKE :q ESCAPE '\\')");
        }
        return new Query(sql, f);
    }

    private final class Query {
        private final StringBuilder sql;
        private final MaterialFilter f;

        Query(StringBuilder sql, MaterialFilter f) {
            this.sql = sql;
            this.f = f;
        }

        Query append(String more) {
            sql.append(more);
            return this;
        }

        JdbcClient.StatementSpec run() {
            JdbcClient.StatementSpec spec = jdbc.sql(sql.toString());
            if (f.curriculumId() != null) {
                spec = spec.param("curriculum", f.curriculumId());
            }
            if (f.categoryId() != null) {
                spec = spec.param("category", f.categoryId());
            }
            if (f.types() != null && !f.types().isEmpty()) {
                spec = spec.param("types", f.types().stream().map(Enum::name).toList());
            }
            if (f.status() != null) {
                spec = spec.param("status", f.status().name());
            }
            if (f.approval() != null) {
                spec = spec.param("approval", f.approval().name());
            }
            if (f.titleContains() != null) {
                spec = spec.param("q", "%" + f.titleContains().trim().replace("\\", "\\\\").replace("%", "\\%")
                        .replace("_", "\\_") + "%");
            }
            return spec;
        }
    }

    private static Curriculum curriculum(ResultSet rs, int n) throws SQLException {
        return new Curriculum(
                rs.getObject("id", UUID.class), rs.getString("board"), rs.getString("level"), rs.getString("subject"),
                rs.getString("subject_code"), rs.getObject("category_id", UUID.class),
                Curriculum.Status.valueOf(rs.getString("status")),
                rs.getLong("material_count"), rs.getInt("version"), instant(rs, "created_at"),
                instant(rs, "updated_at"));
    }

    private static Material material(ResultSet rs, int n) throws SQLException {
        return new Material(
                rs.getObject("id", UUID.class), rs.getObject("curriculum_id", UUID.class), rs.getString("title"),
                Material.Type.valueOf(rs.getString("material_type")), rs.getString("author"),
                rs.getString("publisher"), rs.getString("edition"), (Integer) rs.getObject("publication_year"),
                rs.getString("source"), rs.getString("licence"), rs.getString("notes"),
                Material.Status.valueOf(rs.getString("status")),
                Material.Approval.valueOf(rs.getString("approval_status")), rs.getInt("current_version_no"),
                version(rs, "v_"), List.of(), rs.getInt("version"), rs.getObject("created_by", UUID.class),
                instant(rs, "created_at"), instant(rs, "updated_at"), rs.getObject("approved_by", UUID.class),
                instant(rs, "approved_at"), rs.getString("review_note"));
    }

    private static MaterialVersion version(ResultSet rs, String p) throws SQLException {
        return new MaterialVersion(
                rs.getObject(p + "id", UUID.class), rs.getInt(p + "version_no"), rs.getString(p + "storage_key"),
                rs.getString(p + "original_filename"), FileType.valueOf(rs.getString(p + "file_type")),
                rs.getLong(p + "size_bytes"), rs.getString(p + "sha256"),
                MaterialVersion.Processing.valueOf(rs.getString(p + "processing_status")),
                rs.getString(p + "processing_error"), rs.getObject(p + "uploaded_by", UUID.class),
                instant(rs, p + "uploaded_at"), (Integer) rs.getObject(p + "page_count"),
                (Integer) rs.getObject(p + "text_page_count"), (Integer) rs.getObject(p + "ocr_page_count"),
                (Integer) rs.getObject(p + "unread_page_count"),
                warnings(rs.getString(p.isEmpty() ? "warnings_text" : p + "warnings")), rs.getInt(p + "processing_runs"),
                instant(rs, p + "processed_at"));
    }

    private static List<String> warnings(String jsonArray) {
        if (jsonArray == null || jsonArray.isBlank()) {
            return List.of();
        }
        List<String> out = new java.util.ArrayList<>();
        JsonMapper.shared().readTree(jsonArray).forEach(n -> out.add(n.asString()));
        return List.copyOf(out);
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime t = rs.getObject(column, OffsetDateTime.class);
        return t == null ? null : t.toInstant();
    }
}
