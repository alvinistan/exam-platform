package com.leenex.exam.knowledge.retrieval;

import com.leenex.exam.knowledge.ai.Vectors;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Chunks of approved materials, their embeddings, and what indexing needs to read. */
@Repository
public class ChunkStore {

    /** A version's material, for deciding whether it may be indexed. */
    public record VersionInfo(UUID versionId, UUID materialId, String materialTitle, int versionNo, boolean current,
            boolean approved, boolean active, Instant approvedAt, Instant chunkedAt, Integer chunkCount) {

        public boolean indexable() {
            return current && approved && active;
        }
    }

    public record Pending(UUID id, String text, String context) {
    }

    public record Stats(int chunks, int embedded, int embeddedWithOtherModel) {
    }

    private final JdbcClient jdbc;

    public ChunkStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    private static Instant time(Timestamp t) {
        return t == null ? null : t.toInstant();
    }

    public Optional<VersionInfo> version(UUID versionId) {
        return jdbc.sql("""
                        SELECT v.id, v.material_id, m.title, v.version_no, (m.current_version_no = v.version_no) AS current,
                               (m.approval_status = 'APPROVED') AS approved, (m.status = 'ACTIVE') AS active,
                               m.approved_at, v.chunked_at, v.chunk_count
                          FROM material_version v JOIN material m ON m.id = v.material_id
                         WHERE v.id = :id""")
                .param("id", versionId)
                .query((rs, n) -> new VersionInfo(rs.getObject("id", UUID.class), rs.getObject("material_id", UUID.class),
                        rs.getString("title"), rs.getInt("version_no"), rs.getBoolean("current"),
                        rs.getBoolean("approved"), rs.getBoolean("active"), time(rs.getTimestamp("approved_at")),
                        time(rs.getTimestamp("chunked_at")), (Integer) rs.getObject("chunk_count")))
                .optional();
    }

    /** The current version of a material. */
    public Optional<VersionInfo> currentVersion(UUID materialId) {
        return jdbc.sql("""
                        SELECT v.id FROM material_version v JOIN material m ON m.id = v.material_id
                         WHERE m.id = :id AND v.version_no = m.current_version_no""")
                .param("id", materialId).query(UUID.class).optional().flatMap(this::version);
    }

    /** Current versions of approved, active materials. */
    public List<UUID> indexableVersions() {
        return jdbc.sql("""
                        SELECT v.id FROM material_version v JOIN material m ON m.id = v.material_id
                         WHERE v.version_no = m.current_version_no AND m.approval_status = 'APPROVED' AND m.status = 'ACTIVE'
                         ORDER BY m.title, v.id""")
                .query(UUID.class).list();
    }

    public List<Chunker.Page> pages(UUID versionId) {
        return jdbc.sql("SELECT page_no, text FROM document_page WHERE version_id = :v ORDER BY page_no")
                .param("v", versionId).query((rs, n) -> new Chunker.Page(rs.getInt("page_no"), rs.getString("text"))).list();
    }

    /** Approved sections, and rejected ones (their pages are left out where they are the deepest section). */
    public List<Chunker.Section> indexSections(UUID versionId) {
        return jdbc.sql("""
                        SELECT id, level, page_from, page_to, review_status = 'REJECTED' AS excluded FROM document_section
                         WHERE version_id = :v AND review_status IN ('APPROVED', 'REJECTED') AND page_from IS NOT NULL""")
                .param("v", versionId)
                .query((rs, n) -> new Chunker.Section(rs.getObject("id", UUID.class), rs.getInt("level"),
                        rs.getInt("page_from"), (Integer) rs.getObject("page_to"), rs.getBoolean("excluded")))
                .list();
    }

    /**
     * Replaces a version's chunks. Chunks whose text is unchanged keep their embedding, so indexing again doesn't pay
     * for the same embeddings twice. Call inside a transaction; the version row is locked so two runs can't mix.
     */
    public int replace(UUID versionId, List<Chunker.Piece> pieces) {
        jdbc.sql("SELECT id FROM material_version WHERE id = :v FOR UPDATE").param("v", versionId).query(UUID.class).single();
        jdbc.sql("CREATE TEMP TABLE IF NOT EXISTS old_embedding (hash text, embedding vector(768), model uuid, at timestamptz) ON COMMIT DROP")
                .update();
        jdbc.sql("TRUNCATE old_embedding").update();
        jdbc.sql("""
                        INSERT INTO old_embedding
                        SELECT DISTINCT ON (content_hash) content_hash, embedding, embedding_model_id, embedded_at
                          FROM chunk WHERE version_id = :v AND embedding IS NOT NULL
                         ORDER BY content_hash, embedded_at DESC""")
                .param("v", versionId).update();
        jdbc.sql("DELETE FROM chunk WHERE version_id = :v").param("v", versionId).update();
        int position = 0;
        for (Chunker.Piece p : pieces) {
            jdbc.sql("""
                            INSERT INTO chunk (id, version_id, section_id, position, page_from, page_to, text, char_count,
                                               content_hash, embedding, embedding_model_id, embedded_at)
                            SELECT :id, :v, :section, :pos, :from, :to, :text, :chars, :hash, o.embedding, o.model, o.at
                              FROM (SELECT 1) one LEFT JOIN old_embedding o ON o.hash = :hash""")
                    .param("id", UUID.randomUUID()).param("v", versionId).param("section", p.sectionId())
                    .param("pos", position++).param("from", p.pageFrom()).param("to", p.pageTo())
                    .param("text", p.text()).param("chars", p.text().length()).param("hash", sha256(p.text()))
                    .update();
        }
        jdbc.sql("UPDATE material_version SET chunked_at = now(), chunk_count = :n WHERE id = :v")
                .param("v", versionId).param("n", pieces.size()).update();
        return pieces.size();
    }

    /** Chunks of the version without an embedding from {@code modelId}, with their material and section for context. */
    public List<Pending> needingEmbedding(UUID versionId, UUID modelId, int limit) {
        return jdbc.sql("""
                        SELECT c.id, c.text, m.title || coalesce(' — ' || s.title, '') AS context
                          FROM chunk c
                          JOIN material_version v ON v.id = c.version_id
                          JOIN material m ON m.id = v.material_id
                          LEFT JOIN document_section s ON s.id = c.section_id
                         WHERE c.version_id = :v AND c.embedding_model_id IS DISTINCT FROM :model
                         ORDER BY c.position LIMIT :limit""")
                .param("v", versionId).param("model", modelId).param("limit", limit)
                .query((rs, n) -> new Pending(rs.getObject("id", UUID.class), rs.getString("text"), rs.getString("context")))
                .list();
    }

    public int countNeedingEmbedding(UUID versionId, UUID modelId) {
        return jdbc.sql("SELECT count(*) FROM chunk WHERE version_id = :v AND embedding_model_id IS DISTINCT FROM :model")
                .param("v", versionId).param("model", modelId).query(Integer.class).single();
    }

    public void saveEmbedding(UUID chunkId, float[] vector, UUID modelId) {
        jdbc.sql("""
                        UPDATE chunk SET embedding = CAST(:vec AS vector), embedding_model_id = :model, embedded_at = now()
                         WHERE id = :id""")
                .param("id", chunkId).param("vec", Vectors.literal(vector)).param("model", modelId).update();
    }

    public Stats stats(UUID versionId, UUID modelId) {
        return jdbc.sql("""
                        SELECT count(*) AS chunks,
                               count(*) FILTER (WHERE embedding IS NOT NULL AND embedding_model_id = :model) AS embedded,
                               count(*) FILTER (WHERE embedding IS NOT NULL AND embedding_model_id IS DISTINCT FROM :model) AS other
                          FROM chunk WHERE version_id = :v""")
                .param("v", versionId).param("model", modelId)
                .query((rs, n) -> new Stats(rs.getInt("chunks"), rs.getInt("embedded"), rs.getInt("other"))).single();
    }

    static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
