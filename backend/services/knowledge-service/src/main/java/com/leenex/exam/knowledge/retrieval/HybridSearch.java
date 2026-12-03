package com.leenex.exam.knowledge.retrieval;

import com.leenex.exam.knowledge.ai.AiCallException;
import com.leenex.exam.knowledge.ai.AiGateway;
import com.leenex.exam.knowledge.ai.AiModel;
import com.leenex.exam.knowledge.ai.AiUnavailable;
import com.leenex.exam.knowledge.ai.Vectors;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Finds evidence in approved materials: keyword search (PostgreSQL full text) and meaning search (pgvector), merged
 * by reciprocal rank fusion. Only the current version of approved, active materials is searched. When no embedding
 * model is set up, or the budget stops the query's embedding, it falls back to keywords only and says so.
 */
@Service
public class HybridSearch {

    /** Each list contributes 1 / (K + rank); 60 is the usual choice and keeps one list from dominating. */
    static final int RRF_K = 60;
    static final int CANDIDATES = 50;

    public enum Mode {
        HYBRID, KEYWORD_ONLY
    }

    /** @param nodeId optional knowledge-graph node to focus on: its pieces, and its approved neighbours', rank higher */
    public record Query(String text, UUID curriculumId, UUID materialId, UUID nodeId, int limit) {

        public Query(String text, UUID curriculumId, UUID materialId, int limit) {
            this(text, curriculumId, materialId, null, limit);
        }
    }

    public record Hit(UUID chunkId, UUID materialId, String materialTitle, int versionNo, UUID sectionId,
            String sectionTitle, int pageFrom, int pageTo, String text, Integer keywordRank, Integer meaningRank,
            Integer graphRank, Double similarity, double score) {
    }

    public record Result(Mode mode, String notice, List<Hit> hits) {
    }

    record Row(UUID chunkId, UUID materialId, String materialTitle, int versionNo, UUID sectionId,
            String sectionTitle, int pageFrom, int pageTo, String text, Double distance) {
    }

    private static final String FROM = """
             FROM chunk c
             JOIN material_version v ON v.id = c.version_id
             JOIN material m ON m.id = v.material_id AND v.version_no = m.current_version_no
             LEFT JOIN document_section s ON s.id = c.section_id
            WHERE m.approval_status = 'APPROVED' AND m.status = 'ACTIVE'
              AND (CAST(:curriculum AS uuid) IS NULL OR m.curriculum_id = :curriculum)
              AND (CAST(:material AS uuid) IS NULL OR m.id = :material)
            """;

    private static final String COLUMNS = """
            SELECT c.id, m.id AS material_id, m.title AS material_title, v.version_no, c.section_id,
                   s.title AS section_title, c.page_from, c.page_to, c.text""";

    private final JdbcClient jdbc;
    private final AiGateway ai;
    private final TransactionTemplate tx;

    public HybridSearch(JdbcClient jdbc, AiGateway ai, TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.ai = ai;
        this.tx = tx;
    }

    public Result search(Query q) {
        List<Row> keyword = keyword(q);
        Optional<AiModel> model = ai.embeddingModel();
        List<Row> meaning = List.of();
        String notice = null;
        if (model.isEmpty()) {
            notice = "Keyword search only: no embedding model is set up in AI settings.";
        } else {
            try {
                float[] v = ai.embed(List.of(q.text()), null).getFirst();
                meaning = meaning(q, v, model.get().id());
            } catch (AiUnavailable | AiCallException e) {
                notice = "Keyword search only: " + e.getMessage();
            }
        }
        List<Row> graph = q.nodeId() == null ? List.of() : graph(q);
        return new Result(notice == null ? Mode.HYBRID : Mode.KEYWORD_ONLY, notice, fuse(keyword, meaning, graph, q.limit()));
    }

    /**
     * Pieces linked to the focus node and to its approved neighbours: what it contains (all levels down), what it
     * covers, its prerequisites and related nodes. The node's own pieces come first, then by keyword match.
     */
    private List<Row> graph(Query q) {
        return jdbc.sql(COLUMNS + ", NULL::float8 AS distance" + FROM + """
                          AND c.id IN (
                              SELECT ns.chunk_id FROM node_source ns
                               WHERE ns.node_id IN (
                                   WITH RECURSIVE down(id) AS (
                                       SELECT CAST(:node AS uuid)
                                       UNION
                                       SELECT e.to_id FROM knowledge_edge e JOIN down d ON e.from_id = d.id
                                        WHERE e.relation = 'CONTAINS' AND e.status = 'APPROVED')
                                   SELECT id FROM down
                                   UNION
                                   SELECT CASE WHEN e.from_id = :node THEN e.to_id ELSE e.from_id END
                                     FROM knowledge_edge e
                                    WHERE (e.from_id = :node OR e.to_id = :node) AND e.status = 'APPROVED'
                                      AND e.relation IN ('COVERS', 'PREREQUISITE', 'RELATED')))
                          AND EXISTS (SELECT 1 FROM knowledge_node n WHERE n.id = :node AND n.status = 'APPROVED')
                        ORDER BY (c.id IN (SELECT chunk_id FROM node_source WHERE node_id = :node)) DESC,
                                 ts_rank_cd(c.tsv, websearch_to_tsquery('english', :q)) DESC, c.position, c.id
                        LIMIT :n""")
                .param("q", q.text()).param("node", q.nodeId()).param("curriculum", q.curriculumId())
                .param("material", q.materialId()).param("n", CANDIDATES).query(this::row).list();
    }

    private List<Row> keyword(Query q) {
        return jdbc.sql(COLUMNS + ", NULL::float8 AS distance" + FROM + """
                          AND c.tsv @@ websearch_to_tsquery('english', :q)
                        ORDER BY ts_rank_cd(c.tsv, websearch_to_tsquery('english', :q)) DESC, c.id
                        LIMIT :n""")
                .param("q", q.text()).param("curriculum", q.curriculumId()).param("material", q.materialId())
                .param("n", CANDIDATES).query(this::row).list();
    }

    private List<Row> meaning(Query q, float[] vector, UUID modelId) {
        // Filters are applied while the index is walked (pgvector 0.8 iterative scan), so filtered searches still fill.
        return tx.execute(s -> {
            jdbc.sql("SET LOCAL hnsw.iterative_scan = relaxed_order").update();
            return jdbc.sql(COLUMNS + ", c.embedding <=> CAST(:vec AS vector) AS distance" + FROM + """
                              AND c.embedding_model_id = :model
                            ORDER BY c.embedding <=> CAST(:vec AS vector)
                            LIMIT :n""")
                    .param("vec", Vectors.literal(vector)).param("model", modelId).param("curriculum", q.curriculumId())
                    .param("material", q.materialId()).param("n", CANDIDATES).query(this::row).list();
        });
    }

    private Row row(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
        Object d = rs.getObject("distance");
        return new Row(rs.getObject("id", UUID.class), rs.getObject("material_id", UUID.class),
                rs.getString("material_title"), rs.getInt("version_no"), rs.getObject("section_id", UUID.class),
                rs.getString("section_title"), rs.getInt("page_from"), rs.getInt("page_to"), rs.getString("text"),
                d == null ? null : ((Number) d).doubleValue());
    }

    static List<Hit> fuse(List<Row> keyword, List<Row> meaning, List<Row> graph, int limit) {
        record Acc(Row row, Integer k, Integer m, Integer g, Double distance, double score) {
        }
        Map<UUID, Acc> by = new HashMap<>();
        for (int i = 0; i < keyword.size(); i++) {
            Row r = keyword.get(i);
            by.put(r.chunkId(), new Acc(r, i + 1, null, null, null, 1.0 / (RRF_K + i + 1)));
        }
        for (int i = 0; i < meaning.size(); i++) {
            Row r = meaning.get(i);
            double add = 1.0 / (RRF_K + i + 1);
            int rank = i + 1;
            by.merge(r.chunkId(), new Acc(r, null, rank, null, r.distance(), add),
                    (a, b) -> new Acc(a.row(), a.k(), rank, null, r.distance(), a.score() + add));
        }
        for (int i = 0; i < graph.size(); i++) {
            Row r = graph.get(i);
            double add = 1.0 / (RRF_K + i + 1);
            int rank = i + 1;
            by.merge(r.chunkId(), new Acc(r, null, null, rank, null, add),
                    (a, b) -> new Acc(a.row(), a.k(), a.m(), rank, a.distance(), a.score() + add));
        }
        List<Acc> all = new ArrayList<>(by.values());
        all.sort(Comparator.comparingDouble(Acc::score).reversed().thenComparing(a -> a.row().chunkId()));
        return all.stream().limit(limit).map(a -> new Hit(a.row().chunkId(), a.row().materialId(), a.row().materialTitle(),
                a.row().versionNo(), a.row().sectionId(), a.row().sectionTitle(), a.row().pageFrom(), a.row().pageTo(),
                a.row().text(), a.k(), a.m(), a.g(), a.distance() == null ? null : 1 - a.distance(),
                Math.round(a.score() * 1e6) / 1e6)).toList();
    }
}
