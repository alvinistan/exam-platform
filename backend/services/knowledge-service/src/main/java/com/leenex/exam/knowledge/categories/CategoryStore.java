package com.leenex.exam.knowledge.categories;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** A category's own AI settings and guidance, and what is filed under it. */
@Repository
public class CategoryStore {

    /** A category's settings; version 0 means none saved yet (all defaults). */
    public record Settings(UUID categoryId, UUID generationModelId, UUID validationModelId, boolean allowSameProvider,
            String writerInstructions, String checkerInstructions, String guidance, int version, UUID updatedBy,
            Instant updatedAt) {

        static Settings defaults(UUID categoryId) {
            return new Settings(categoryId, null, null, false, null, null, null, 0, null, null);
        }
    }

    /** How much is filed under a category. Materials count active ones only. */
    public record Counts(int curricula, int books, int papers, int images, int otherMaterials, int approvedMaterials,
            int paperReadings, int writingRequests, int drafts) {
    }

    private final JdbcClient jdbc;

    public CategoryStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public int detach(UUID categoryId) {
        jdbc.sql("DELETE FROM category_setting WHERE category_id = :c").param("c", categoryId).update();
        return jdbc.sql("UPDATE curriculum SET category_id = NULL WHERE category_id = :c").param("c", categoryId).update();
    }

    public Settings settings(UUID categoryId) {
        return jdbc.sql("SELECT * FROM category_setting WHERE category_id = :c").param("c", categoryId)
                .query((rs, n) -> {
                    Timestamp at = rs.getTimestamp("updated_at");
                    return new Settings(categoryId, rs.getObject("generation_model_id", UUID.class),
                            rs.getObject("validation_model_id", UUID.class), rs.getBoolean("allow_same_provider"),
                            rs.getString("writer_instructions"), rs.getString("checker_instructions"),
                            rs.getString("guidance"), rs.getInt("version"), rs.getObject("updated_by", UUID.class),
                            at == null ? null : at.toInstant());
                })
                .optional().orElseGet(() -> Settings.defaults(categoryId));
    }

    /** Saves the settings if {@code expectedVersion} is still current (0 for a category never saved). */
    public boolean save(Settings s, int expectedVersion, UUID by) {
        if (expectedVersion == 0) {
            return jdbc.sql("""
                            INSERT INTO category_setting (category_id, generation_model_id, validation_model_id,
                                                          allow_same_provider, writer_instructions, checker_instructions,
                                                          guidance, version, updated_by)
                            VALUES (:c, :gen, :val, :same, :writer, :checker, :guidance, 1, :by)
                            ON CONFLICT (category_id) DO NOTHING""")
                    .params(params(s, by)).update() == 1;
        }
        return jdbc.sql("""
                        UPDATE category_setting
                           SET generation_model_id = :gen, validation_model_id = :val, allow_same_provider = :same,
                               writer_instructions = :writer, checker_instructions = :checker, guidance = :guidance,
                               version = version + 1, updated_by = :by, updated_at = now()
                         WHERE category_id = :c AND version = :v""")
                .params(params(s, by)).param("v", expectedVersion).update() == 1;
    }

    private static java.util.Map<String, Object> params(Settings s, UUID by) {
        java.util.Map<String, Object> p = new java.util.HashMap<>();
        p.put("c", s.categoryId());
        p.put("gen", s.generationModelId());
        p.put("val", s.validationModelId());
        p.put("same", s.allowSameProvider());
        p.put("writer", s.writerInstructions());
        p.put("checker", s.checkerInstructions());
        p.put("guidance", s.guidance());
        p.put("by", by);
        return p;
    }

    /** The writer's or checker's note for a category, or null. */
    public Optional<String> note(UUID categoryId, boolean forChecker) {
        if (categoryId == null) {
            return Optional.empty();
        }
        return jdbc.sql("SELECT " + (forChecker ? "checker_instructions" : "writer_instructions")
                        + " FROM category_setting WHERE category_id = :c")
                .param("c", categoryId).query(String.class).optional().filter(n -> n != null && !n.isBlank());
    }

    public Counts counts(UUID categoryId) {
        return jdbc.sql("""
                        WITH cur AS (SELECT id FROM curriculum WHERE category_id = :c AND status = 'ACTIVE'),
                             mat AS (SELECT m.* FROM material m WHERE m.curriculum_id IN (SELECT id FROM curriculum WHERE category_id = :c)
                                       AND m.status = 'ACTIVE')
                        SELECT (SELECT count(*) FROM cur) AS curricula,
                               (SELECT count(*) FROM mat WHERE material_type IN ('TEXTBOOK', 'NOTES', 'SYLLABUS')) AS books,
                               (SELECT count(*) FROM mat WHERE material_type IN ('PAST_PAPER', 'MODEL_PAPER', 'MARK_SCHEME')) AS papers,
                               (SELECT count(*) FROM mat WHERE material_type = 'IMAGE') AS images,
                               (SELECT count(*) FROM mat WHERE material_type IN ('ANSWER_SCRIPT', 'QUESTION_BANK', 'OTHER')) AS other,
                               (SELECT count(*) FROM mat WHERE approval_status = 'APPROVED') AS approved,
                               (SELECT count(*) FROM paper_extraction e JOIN material_version v ON v.id = e.paper_version_id
                                  JOIN mat ON mat.id = v.material_id) AS readings,
                               (SELECT count(*) FROM generation_request r
                                 WHERE r.curriculum_id IN (SELECT id FROM curriculum WHERE category_id = :c)) AS requests,
                               (SELECT count(*) FROM generated_question q
                                 WHERE q.status = 'DRAFT'
                                   AND q.curriculum_id IN (SELECT id FROM curriculum WHERE category_id = :c)) AS drafts""")
                .param("c", categoryId)
                .query((rs, n) -> new Counts(rs.getInt("curricula"), rs.getInt("books"), rs.getInt("papers"),
                        rs.getInt("images"), rs.getInt("other"), rs.getInt("approved"), rs.getInt("readings"),
                        rs.getInt("requests"), rs.getInt("drafts")))
                .single();
    }
}
