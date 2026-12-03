package com.leenex.exam.knowledge.images;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Labels on images: one set per image version, with unchanging revisions (Phase 12). */
@Repository
public class LabelStore {

    public record LabelSet(UUID id, UUID materialId, int versionNo, int latestRevision, Integer approvedRevision,
                           UUID approvedBy, Instant approvedAt, int version) {
    }

    public record Revision(int revisionNo, List<ImageLabels.Marker> markers, String altText, String note, UUID createdBy,
                           Instant createdAt) {
    }

    private final JdbcClient jdbc;
    private final JsonMapper json;

    public LabelStore(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public Optional<LabelSet> find(UUID materialId, int versionNo) {
        return jdbc.sql("SELECT * FROM image_annotation WHERE material_id = :m AND version_no = :v")
                .param("m", materialId).param("v", versionNo).query(this::mapSet).optional();
    }

    public Optional<Revision> revision(UUID setId, int revisionNo) {
        return jdbc.sql("SELECT * FROM annotation_revision WHERE annotation_id = :id AND revision_no = :n")
                .param("id", setId).param("n", revisionNo).query(this::mapRevision).optional();
    }

    /** Newest first. */
    public List<Revision> revisions(UUID setId) {
        return jdbc.sql("SELECT * FROM annotation_revision WHERE annotation_id = :id ORDER BY revision_no DESC")
                .param("id", setId).query(this::mapRevision).list();
    }

    /**
     * Saves a new revision. {@code expectedVersion} is 0 before the first save. False when someone saved in between
     * (the set's version moved on, or another first save won).
     */
    public boolean save(UUID materialId, int versionNo, int expectedVersion, List<ImageLabels.Marker> markers,
                        String altText, String note, UUID by) {
        UUID setId;
        int next;
        if (expectedVersion == 0) {
            setId = UUID.randomUUID();
            int made = jdbc.sql("""
                    INSERT INTO image_annotation (id, material_id, version_no, latest_revision, version, created_by)
                    VALUES (:id, :m, :v, 1, 1, :by) ON CONFLICT (material_id, version_no) DO NOTHING""")
                    .param("id", setId).param("m", materialId).param("v", versionNo).param("by", by).update();
            if (made == 0) {
                return false;
            }
            next = 1;
        } else {
            Optional<LabelSet> moved = jdbc.sql("""
                    UPDATE image_annotation SET latest_revision = latest_revision + 1, version = version + 1, updated_at = now()
                    WHERE material_id = :m AND version_no = :v AND version = :expected
                    RETURNING *""")
                    .param("m", materialId).param("v", versionNo).param("expected", expectedVersion)
                    .query(this::mapSet).optional();
            if (moved.isEmpty()) {
                return false;
            }
            setId = moved.get().id();
            next = moved.get().latestRevision();
        }
        jdbc.sql("""
                INSERT INTO annotation_revision (annotation_id, revision_no, markers, alt_text, note, created_by)
                VALUES (:id, :n, CAST(:markers AS jsonb), :alt, :note, :by)""")
                .param("id", setId).param("n", next).param("markers", json.writeValueAsString(markers))
                .param("alt", altText).param("note", note).param("by", by).update();
        return true;
    }

    public boolean approve(UUID setId, int revisionNo, int expectedVersion, UUID by) {
        return jdbc.sql("""
                UPDATE image_annotation SET approved_revision = :n, approved_by = :by, approved_at = now(),
                       version = version + 1, updated_at = now()
                WHERE id = :id AND version = :expected AND :n BETWEEN 1 AND latest_revision""")
                .param("id", setId).param("n", revisionNo).param("by", by).param("expected", expectedVersion).update() == 1;
    }

    private LabelSet mapSet(ResultSet rs, int i) throws SQLException {
        java.sql.Timestamp at = rs.getTimestamp("approved_at");
        return new LabelSet(rs.getObject("id", UUID.class), rs.getObject("material_id", UUID.class), rs.getInt("version_no"),
                rs.getInt("latest_revision"), (Integer) rs.getObject("approved_revision"),
                rs.getObject("approved_by", UUID.class), at == null ? null : at.toInstant(), rs.getInt("version"));
    }

    private Revision mapRevision(ResultSet rs, int i) throws SQLException {
        List<ImageLabels.Marker> markers = new ArrayList<>();
        for (JsonNode n : json.readTree(rs.getString("markers"))) {
            markers.add(new ImageLabels.Marker(n.path("letter").asString(""), n.path("x").asDouble(),
                    n.path("y").asDouble(), n.path("text").isNull() ? null : n.path("text").asString("")));
        }
        return new Revision(rs.getInt("revision_no"), markers, rs.getString("alt_text"), rs.getString("note"),
                rs.getObject("created_by", UUID.class), rs.getTimestamp("created_at").toInstant());
    }
}
