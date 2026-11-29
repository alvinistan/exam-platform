package com.leenex.exam.knowledge.graph;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Nodes, edges, evidence links, syllabus outcomes and approved facts. */
@Repository
public class GraphStore {

    public enum Kind {
        CHAPTER, TOPIC, SUBTOPIC, CONCEPT;

        public static Kind ofLevel(int level) {
            return level == 1 ? CHAPTER : level == 2 ? TOPIC : SUBTOPIC;
        }

        public boolean structural() {
            return this != CONCEPT;
        }
    }

    public enum Relation {
        CONTAINS, COVERS, PREREQUISITE, RELATED
    }

    public enum Status {
        PROPOSED, APPROVED, REJECTED
    }

    public enum Origin {
        STRUCTURE, AI, MANUAL
    }

    public record Node(UUID id, UUID curriculumId, Kind kind, String name, String description, Status status,
            Origin origin, int sourceCount, UUID reviewedBy, Instant reviewedAt, int version, Instant createdAt,
            Instant updatedAt) {
    }

    public record Edge(UUID id, UUID fromId, UUID toId, Relation relation, Status status, Origin origin,
            Instant createdAt) {
    }

    /** A piece of approved material where a node is taught. */
    public record Source(UUID chunkId, UUID materialId, String materialTitle, String sectionTitle, int pageFrom,
            int pageTo, String text) {
    }

    public record Outcome(UUID id, UUID nodeId, String code, String text, int position, Instant createdAt) {
    }

    public record Fact(UUID id, UUID nodeId, String statement, UUID chunkId, UUID materialId, String materialTitle,
            int pageFrom, int pageTo, UUID createdBy, Instant createdAt) {
    }

    /** Only evidence from the current file of approved, active materials counts. */
    static final String LIVE_CHUNK = """
            JOIN material_version v ON v.id = c.version_id
            JOIN material m ON m.id = v.material_id AND v.version_no = m.current_version_no
                             AND m.approval_status = 'APPROVED' AND m.status = 'ACTIVE'
            """;

    private final JdbcClient jdbc;

    public GraphStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    private static Instant time(ResultSet rs, String col) throws SQLException {
        Timestamp t = rs.getTimestamp(col);
        return t == null ? null : t.toInstant();
    }

    private static final String NODE_COLUMNS = """
            SELECT n.*, (SELECT count(*) FROM node_source ns JOIN chunk c ON c.id = ns.chunk_id
            """ + LIVE_CHUNK + """
                          WHERE ns.node_id = n.id) AS source_count
              FROM knowledge_node n
            """;

    private static Node node(ResultSet rs, int i) throws SQLException {
        return new Node(rs.getObject("id", UUID.class), rs.getObject("curriculum_id", UUID.class),
                Kind.valueOf(rs.getString("kind")), rs.getString("name"), rs.getString("description"),
                Status.valueOf(rs.getString("status")), Origin.valueOf(rs.getString("origin")), rs.getInt("source_count"),
                rs.getObject("reviewed_by", UUID.class), time(rs, "reviewed_at"), rs.getInt("version"),
                time(rs, "created_at"), time(rs, "updated_at"));
    }

    private static Edge edge(ResultSet rs, int i) throws SQLException {
        return new Edge(rs.getObject("id", UUID.class), rs.getObject("from_id", UUID.class),
                rs.getObject("to_id", UUID.class), Relation.valueOf(rs.getString("relation")),
                Status.valueOf(rs.getString("status")), Origin.valueOf(rs.getString("origin")), time(rs, "created_at"));
    }

    // ---- nodes ----

    public List<Node> nodes(UUID curriculumId) {
        return jdbc.sql(NODE_COLUMNS + " WHERE n.curriculum_id = :c ORDER BY n.kind, n.name").param("c", curriculumId)
                .query(GraphStore::node).list();
    }

    public Optional<Node> node(UUID id) {
        return jdbc.sql(NODE_COLUMNS + " WHERE n.id = :id").param("id", id).query(GraphStore::node).optional();
    }

    public Optional<Node> nodeByKey(UUID curriculumId, Kind kind, String key) {
        return jdbc.sql(NODE_COLUMNS + " WHERE n.curriculum_id = :c AND n.kind = :k AND n.match_key = :key")
                .param("c", curriculumId).param("k", kind.name()).param("key", key).query(GraphStore::node).optional();
    }

    /** The node with this kind and name in the curriculum, created if missing. An existing node keeps its status. */
    public UUID findOrCreate(UUID curriculumId, Kind kind, String name, String description, Status status, Origin origin,
            UUID by) {
        String key = Names.key(name);
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO knowledge_node (id, curriculum_id, kind, name, match_key, description, status, origin,
                                                    reviewed_by, reviewed_at)
                        VALUES (:id, :c, :kind, :name, :key, :desc, :status, :origin, :by,
                                CASE WHEN :status = 'PROPOSED' THEN NULL ELSE now() END)
                        ON CONFLICT (curriculum_id, kind, match_key) DO NOTHING""")
                .param("id", id).param("c", curriculumId).param("kind", kind.name()).param("name", Names.clean(name))
                .param("key", key).param("desc", description).param("status", status.name())
                .param("origin", origin.name()).param("by", status == Status.PROPOSED ? null : by).update();
        return jdbc.sql("SELECT id FROM knowledge_node WHERE curriculum_id = :c AND kind = :kind AND match_key = :key")
                .param("c", curriculumId).param("kind", kind.name()).param("key", key).query(UUID.class).single();
    }

    public boolean updateNode(UUID id, int expectedVersion, String name, String description, Status status, UUID by) {
        return jdbc.sql("""
                        UPDATE knowledge_node
                           SET name = :name, match_key = :key, description = :desc,
                               reviewed_by = CASE WHEN status <> :status THEN :by ELSE reviewed_by END,
                               reviewed_at = CASE WHEN status <> :status THEN now() ELSE reviewed_at END,
                               status = :status, version = version + 1, updated_at = now()
                         WHERE id = :id AND version = :expected""")
                .param("id", id).param("expected", expectedVersion).param("name", Names.clean(name))
                .param("key", Names.key(name)).param("desc", description).param("status", status.name())
                .param("by", by).update() == 1;
    }

    public boolean keyTaken(UUID curriculumId, Kind kind, String key, UUID except) {
        return jdbc.sql("""
                        SELECT count(*) FROM knowledge_node
                         WHERE curriculum_id = :c AND kind = :k AND match_key = :key AND id <> :except""")
                .param("c", curriculumId).param("k", kind.name()).param("key", key).param("except", except)
                .query(Integer.class).single() > 0;
    }

    /** Approves every proposed node and edge of the curriculum (edges only when both ends are approved). */
    public int approveProposed(UUID curriculumId, UUID by) {
        int n = jdbc.sql("""
                        UPDATE knowledge_node SET status = 'APPROVED', reviewed_by = :by, reviewed_at = now(),
                               version = version + 1, updated_at = now()
                         WHERE curriculum_id = :c AND status = 'PROPOSED'""")
                .param("c", curriculumId).param("by", by).update();
        return n + jdbc.sql("""
                        UPDATE knowledge_edge e SET status = 'APPROVED'
                          FROM knowledge_node a, knowledge_node b
                         WHERE e.status = 'PROPOSED' AND a.id = e.from_id AND b.id = e.to_id
                           AND a.curriculum_id = :c AND a.status = 'APPROVED' AND b.status = 'APPROVED'""")
                .param("c", curriculumId).update();
    }

    /**
     * Moves everything from {@code sources} onto {@code target} (edges, evidence, outcomes, facts) and deletes the
     * sources. Edges that would duplicate one the target already has, or point at the target itself, are dropped.
     */
    public void merge(UUID target, List<UUID> sources) {
        for (UUID s : sources) {
            jdbc.sql("""
                            INSERT INTO knowledge_edge (id, from_id, to_id, relation, status, origin, created_by, created_at)
                            SELECT gen_random_uuid(), CASE WHEN from_id = :s THEN :t ELSE from_id END,
                                   CASE WHEN to_id = :s THEN :t ELSE to_id END, relation, status, origin, created_by, created_at
                              FROM knowledge_edge
                             WHERE (from_id = :s OR to_id = :s)
                               AND (CASE WHEN from_id = :s THEN :t ELSE from_id END) <> (CASE WHEN to_id = :s THEN :t ELSE to_id END)
                            ON CONFLICT (from_id, to_id, relation) DO NOTHING""")
                    .param("s", s).param("t", target).update();
            jdbc.sql("INSERT INTO node_source (node_id, chunk_id) SELECT :t, chunk_id FROM node_source WHERE node_id = :s ON CONFLICT DO NOTHING")
                    .param("s", s).param("t", target).update();
            jdbc.sql("UPDATE syllabus_outcome SET node_id = :t WHERE node_id = :s").param("s", s).param("t", target).update();
            jdbc.sql("UPDATE approved_fact SET node_id = :t WHERE node_id = :s").param("s", s).param("t", target).update();
            jdbc.sql("DELETE FROM knowledge_node WHERE id = :s").param("s", s).update();
        }
        jdbc.sql("UPDATE knowledge_node SET version = version + 1, updated_at = now() WHERE id = :t").param("t", target).update();
    }

    // ---- edges ----

    public List<Edge> edges(UUID curriculumId) {
        return jdbc.sql("""
                        SELECT e.* FROM knowledge_edge e JOIN knowledge_node a ON a.id = e.from_id
                         WHERE a.curriculum_id = :c ORDER BY e.relation, e.created_at""")
                .param("c", curriculumId).query(GraphStore::edge).list();
    }

    public List<Edge> edgesOf(UUID nodeId) {
        return jdbc.sql("SELECT * FROM knowledge_edge WHERE from_id = :n OR to_id = :n ORDER BY relation, created_at")
                .param("n", nodeId).query(GraphStore::edge).list();
    }

    public Optional<Edge> edge(UUID id) {
        return jdbc.sql("SELECT * FROM knowledge_edge WHERE id = :id").param("id", id).query(GraphStore::edge).optional();
    }

    /** Adds the edge, or leaves an existing one as it is. Returns its id. */
    public UUID addEdge(UUID from, UUID to, Relation relation, Status status, Origin origin, UUID by) {
        jdbc.sql("""
                        INSERT INTO knowledge_edge (id, from_id, to_id, relation, status, origin, created_by)
                        VALUES (:id, :from, :to, :rel, :status, :origin, :by)
                        ON CONFLICT (from_id, to_id, relation) DO NOTHING""")
                .param("id", UUID.randomUUID()).param("from", from).param("to", to).param("rel", relation.name())
                .param("status", status.name()).param("origin", origin.name()).param("by", by).update();
        return jdbc.sql("SELECT id FROM knowledge_edge WHERE from_id = :from AND to_id = :to AND relation = :rel")
                .param("from", from).param("to", to).param("rel", relation.name()).query(UUID.class).single();
    }

    public void setEdgeStatus(UUID id, Status status) {
        jdbc.sql("UPDATE knowledge_edge SET status = :s WHERE id = :id").param("id", id).param("s", status.name()).update();
    }

    public void deleteEdge(UUID id) {
        jdbc.sql("DELETE FROM knowledge_edge WHERE id = :id").param("id", id).update();
    }

    /** Whether {@code to} already leads back to {@code from} through edges of this relation (adding it would loop). */
    public boolean wouldLoop(UUID from, UUID to, Relation relation) {
        return jdbc.sql("""
                        WITH RECURSIVE reach(id) AS (
                            SELECT CAST(:to AS uuid)
                            UNION
                            SELECT e.to_id FROM knowledge_edge e JOIN reach r ON e.from_id = r.id
                             WHERE e.relation = :rel AND e.status <> 'REJECTED'
                        )
                        SELECT EXISTS (SELECT 1 FROM reach WHERE id = :from)""")
                .param("from", from).param("to", to).param("rel", relation.name()).query(Boolean.class).single();
    }

    // ---- evidence ----

    public void link(UUID nodeId, UUID chunkId) {
        jdbc.sql("INSERT INTO node_source (node_id, chunk_id) VALUES (:n, :c) ON CONFLICT DO NOTHING")
                .param("n", nodeId).param("c", chunkId).update();
    }

    public List<Source> sources(UUID nodeId, int limit) {
        return jdbc.sql("""
                        SELECT c.id, m.id AS material_id, m.title, s.title AS section_title, c.page_from, c.page_to, c.text
                          FROM node_source ns JOIN chunk c ON c.id = ns.chunk_id
                        """ + LIVE_CHUNK + """
                          LEFT JOIN document_section s ON s.id = c.section_id
                         WHERE ns.node_id = :n
                         ORDER BY m.title, c.position LIMIT :limit""")
                .param("n", nodeId).param("limit", limit)
                .query((rs, i) -> new Source(rs.getObject("id", UUID.class), rs.getObject("material_id", UUID.class),
                        rs.getString("title"), rs.getString("section_title"), rs.getInt("page_from"), rs.getInt("page_to"),
                        rs.getString("text")))
                .list();
    }

    /** A live chunk and the curriculum of its material, for checking a fact's citation. */
    public record LiveChunk(UUID chunkId, UUID materialId, UUID curriculumId, int pageFrom, int pageTo, String text) {
    }

    public Optional<LiveChunk> liveChunk(UUID chunkId) {
        return jdbc.sql("""
                        SELECT c.id, m.id AS material_id, m.curriculum_id, c.page_from, c.page_to, c.text
                          FROM chunk c
                        """ + LIVE_CHUNK + " WHERE c.id = :id")
                .param("id", chunkId)
                .query((rs, i) -> new LiveChunk(rs.getObject("id", UUID.class), rs.getObject("material_id", UUID.class),
                        rs.getObject("curriculum_id", UUID.class), rs.getInt("page_from"), rs.getInt("page_to"),
                        rs.getString("text")))
                .optional();
    }

    // ---- outcomes and facts ----

    public List<Outcome> outcomes(UUID nodeId) {
        return jdbc.sql("SELECT * FROM syllabus_outcome WHERE node_id = :n ORDER BY position, created_at").param("n", nodeId)
                .query((rs, i) -> new Outcome(rs.getObject("id", UUID.class), rs.getObject("node_id", UUID.class),
                        rs.getString("code"), rs.getString("text"), rs.getInt("position"), time(rs, "created_at")))
                .list();
    }

    public UUID addOutcome(UUID nodeId, String code, String text, UUID by) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO syllabus_outcome (id, node_id, code, text, position, created_by)
                        VALUES (:id, :n, :code, :text,
                                (SELECT coalesce(max(position) + 1, 0) FROM syllabus_outcome WHERE node_id = :n), :by)""")
                .param("id", id).param("n", nodeId).param("code", code).param("text", text).param("by", by).update();
        return id;
    }

    public boolean deleteOutcome(UUID id) {
        return jdbc.sql("DELETE FROM syllabus_outcome WHERE id = :id").param("id", id).update() == 1;
    }

    public List<Fact> facts(UUID nodeId) {
        return jdbc.sql("""
                        SELECT f.*, m.title FROM approved_fact f JOIN material m ON m.id = f.material_id
                         WHERE f.node_id = :n ORDER BY f.created_at""")
                .param("n", nodeId)
                .query((rs, i) -> new Fact(rs.getObject("id", UUID.class), rs.getObject("node_id", UUID.class),
                        rs.getString("statement"), rs.getObject("chunk_id", UUID.class),
                        rs.getObject("material_id", UUID.class), rs.getString("title"), rs.getInt("page_from"),
                        rs.getInt("page_to"), rs.getObject("created_by", UUID.class), time(rs, "created_at")))
                .list();
    }

    public UUID addFact(UUID nodeId, String statement, LiveChunk source, UUID by) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                        INSERT INTO approved_fact (id, node_id, statement, chunk_id, material_id, page_from, page_to, created_by)
                        VALUES (:id, :n, :s, :chunk, :material, :from, :to, :by)""")
                .param("id", id).param("n", nodeId).param("s", statement).param("chunk", source.chunkId())
                .param("material", source.materialId()).param("from", source.pageFrom()).param("to", source.pageTo())
                .param("by", by).update();
        return id;
    }

    public boolean deleteFact(UUID id) {
        return jdbc.sql("DELETE FROM approved_fact WHERE id = :id").param("id", id).update() == 1;
    }
}
