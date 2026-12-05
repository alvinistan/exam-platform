package com.leenex.exam.knowledge.graph;

import com.leenex.exam.knowledge.jobs.Job;
import com.leenex.exam.knowledge.jobs.JobContext;
import com.leenex.exam.knowledge.jobs.JobHandler;
import com.leenex.exam.knowledge.jobs.JobStore;
import com.leenex.exam.knowledge.jobs.PermanentJobFailure;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Puts an indexed material's approved chapters and topics into the graph ({@code GRAPH_BUILD}, no AI): one node per
 * chapter, topic and subtopic (the same name in another book of the curriculum joins the same node), CONTAINS edges
 * between them, and each node linked to the search pieces that teach it. Queued after every indexing.
 */
@Component
public class GraphBuild implements JobHandler {

    public static final String TYPE = "GRAPH_BUILD";

    private final GraphStore graph;
    private final JobStore jobs;
    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final TransactionTemplate tx;

    public GraphBuild(GraphStore graph, JobStore jobs, JdbcClient jdbc, JsonMapper json, TransactionTemplate tx) {
        this.graph = graph;
        this.jobs = jobs;
        this.jdbc = jdbc;
        this.json = json;
        this.tx = tx;
    }

    record Payload(String versionId) {
    }

    record Result(int nodes, int links) {
    }

    private record Section(UUID id, UUID parentId, int level, String title) {
    }

    public Job enqueue(UUID versionId, String reason, UUID by) {
        return jobs.enqueue(TYPE, "version:" + versionId + ":" + reason,
                json.writeValueAsString(new Payload(versionId.toString())), 3, by);
    }

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public String run(JobContext context) {
        UUID versionId = UUID.fromString(json.readTree(context.payload()).path("versionId").asString());
        UUID curriculumId = jdbc.sql("""
                        SELECT m.curriculum_id FROM material_version v JOIN material m ON m.id = v.material_id
                         WHERE v.id = :v AND v.version_no = m.current_version_no
                           AND m.approval_status = 'APPROVED' AND m.status = 'ACTIVE'""")
                .param("v", versionId).query(UUID.class).optional().orElse(null);
        if (curriculumId == null) {
            if (jdbc.sql("SELECT count(*) FROM material_version WHERE id = :v").param("v", versionId).query(Integer.class)
                    .single() == 0) {
                throw new PermanentJobFailure("The file version no longer exists.");
            }
            return json.writeValueAsString(new Result(0, 0)); // no longer approved: nothing to add
        }
        Result r = tx.execute(s -> build(versionId, curriculumId, null));
        return json.writeValueAsString(r);
    }

    private Result build(UUID versionId, UUID curriculumId, UUID by) {
        List<Section> sections = jdbc.sql("""
                        SELECT id, parent_id, level, title FROM document_section
                         WHERE version_id = :v AND review_status = 'APPROVED' ORDER BY position""")
                .param("v", versionId)
                .query((rs, i) -> new Section(rs.getObject("id", UUID.class), rs.getObject("parent_id", UUID.class),
                        rs.getInt("level"), rs.getString("title")))
                .list();
        Map<UUID, UUID> nodeOf = new HashMap<>();
        for (Section s : sections) {
            nodeOf.put(s.id(), graph.findOrCreate(curriculumId, GraphStore.Kind.ofLevel(s.level()), s.title(), null,
                    GraphStore.Status.APPROVED, GraphStore.Origin.STRUCTURE, by));
        }
        for (Section s : sections) {
            UUID parentNode = s.parentId() == null ? null : nodeOf.get(s.parentId());
            UUID node = nodeOf.get(s.id());
            if (parentNode != null && !parentNode.equals(node)
                    && !graph.wouldLoop(parentNode, node, GraphStore.Relation.CONTAINS)) {
                graph.addEdge(parentNode, node, GraphStore.Relation.CONTAINS, GraphStore.Status.APPROVED,
                        GraphStore.Origin.STRUCTURE, by);
            }
        }
        int links = 0;
        for (var chunk : jdbc.sql("SELECT id, section_id FROM chunk WHERE version_id = :v AND section_id IS NOT NULL")
                .param("v", versionId).query((rs, i) -> Map.entry(rs.getObject("id", UUID.class),
                        rs.getObject("section_id", UUID.class))).list()) {
            UUID node = nodeOf.get(chunk.getValue());
            if (node != null) {
                graph.link(node, chunk.getKey());
                links++;
            }
        }
        jdbc.sql("UPDATE material_version SET graph_linked_at = now() WHERE id = :v").param("v", versionId).update();
        return new Result(nodeOf.values().stream().distinct().toList().size(), links);
    }
}
