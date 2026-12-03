package com.leenex.exam.knowledge.graph;

import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Rules for changing the graph. */
@Service
public class GraphService {

    public record EdgeView(GraphStore.Edge edge, String direction, UUID otherId, String otherName, GraphStore.Kind otherKind) {
    }

    public record NodeDetail(GraphStore.Node node, List<EdgeView> edges, List<GraphStore.Source> sources,
            List<GraphStore.Outcome> outcomes, List<GraphStore.Fact> facts) {
    }

    public record Graph(UUID curriculumId, List<GraphStore.Node> nodes, List<GraphStore.Edge> edges, int proposed) {
    }

    private final GraphStore store;

    public GraphService(GraphStore store) {
        this.store = store;
    }

    public Graph graph(UUID curriculumId) {
        List<GraphStore.Node> nodes = store.nodes(curriculumId);
        List<GraphStore.Edge> edges = store.edges(curriculumId);
        int proposed = (int) (nodes.stream().filter(n -> n.status() == GraphStore.Status.PROPOSED).count()
                + edges.stream().filter(e -> e.status() == GraphStore.Status.PROPOSED).count());
        return new Graph(curriculumId, nodes, edges, proposed);
    }

    public NodeDetail detail(UUID id) {
        GraphStore.Node n = node(id);
        List<EdgeView> edges = store.edgesOf(id).stream().map(e -> {
            boolean out = e.fromId().equals(id);
            UUID other = out ? e.toId() : e.fromId();
            GraphStore.Node o = store.node(other).orElseThrow();
            return new EdgeView(e, out ? "OUT" : "IN", other, o.name(), o.kind());
        }).toList();
        return new NodeDetail(n, edges, store.sources(id, 20), store.outcomes(id), store.facts(id));
    }

    @Transactional
    public NodeDetail add(UUID curriculumId, GraphStore.Kind kind, String name, String description, UUID by) {
        String clean = Names.clean(name);
        if (store.nodeByKey(curriculumId, kind, Names.key(clean)).isPresent()) {
            throw new ApiException(ProblemCode.CONFLICT, "There is already a " + kind.name().toLowerCase() + " with this name.");
        }
        return detail(store.findOrCreate(curriculumId, kind, clean, blank(description), GraphStore.Status.APPROVED,
                GraphStore.Origin.MANUAL, by));
    }

    @Transactional
    public NodeDetail update(UUID id, int expectedVersion, String name, String description, GraphStore.Status status, UUID by) {
        GraphStore.Node n = node(id);
        if (store.keyTaken(n.curriculumId(), n.kind(), Names.key(name), id)) {
            throw new ApiException(ProblemCode.CONFLICT, "There is already a " + n.kind().name().toLowerCase()
                    + " with this name. Merge the two instead.");
        }
        if (!store.updateNode(id, expectedVersion, name, blank(description), status, by)) {
            throw stale();
        }
        return detail(id);
    }

    @Transactional
    public NodeDetail merge(UUID targetId, List<UUID> sourceIds) {
        GraphStore.Node target = node(targetId);
        for (UUID s : sourceIds) {
            GraphStore.Node n = node(s);
            if (s.equals(targetId)) {
                throw invalid("sourceIds", "A node can't be merged into itself.");
            }
            if (!n.curriculumId().equals(target.curriculumId()) || n.kind() != target.kind()) {
                throw invalid("sourceIds", "Only nodes of the same kind in the same curriculum can be merged.");
            }
        }
        store.merge(targetId, sourceIds.stream().distinct().toList());
        return detail(targetId);
    }

    @Transactional
    public NodeDetail addEdge(UUID fromId, UUID toId, GraphStore.Relation relation, UUID by) {
        GraphStore.Node from = node(fromId);
        GraphStore.Node to = node(toId);
        if (fromId.equals(toId)) {
            throw invalid("toId", "A node can't be linked to itself.");
        }
        if (!from.curriculumId().equals(to.curriculumId())) {
            throw invalid("toId", "Both nodes must be in the same curriculum.");
        }
        switch (relation) {
            case CONTAINS -> {
                if (!from.kind().structural() || !to.kind().structural() || from.kind().ordinal() >= to.kind().ordinal()) {
                    throw invalid("relation", "A chapter contains topics, and a topic contains subtopics.");
                }
            }
            case COVERS -> {
                if (!from.kind().structural() || to.kind() != GraphStore.Kind.CONCEPT) {
                    throw invalid("relation", "A chapter or topic covers a concept.");
                }
            }
            default -> {
                // PREREQUISITE and RELATED may link any two nodes
            }
        }
        if (relation == GraphStore.Relation.RELATED && store.edgesOf(toId).stream().anyMatch(
                e -> e.relation() == GraphStore.Relation.RELATED && e.fromId().equals(toId) && e.toId().equals(fromId))) {
            return detail(fromId); // already related the other way round
        }
        if ((relation == GraphStore.Relation.CONTAINS || relation == GraphStore.Relation.PREREQUISITE)
                && store.wouldLoop(fromId, toId, relation)) {
            throw invalid("toId", relation == GraphStore.Relation.PREREQUISITE
                    ? "This would make a loop: “" + to.name() + "” already leads to “" + from.name() + "”."
                    : "This would make a loop in the chapters and topics.");
        }
        store.addEdge(fromId, toId, relation, GraphStore.Status.APPROVED, GraphStore.Origin.MANUAL, by);
        return detail(fromId);
    }

    @Transactional
    public void setEdgeStatus(UUID id, GraphStore.Status status) {
        GraphStore.Edge e = store.edge(id).orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "Link not found."));
        if (status == GraphStore.Status.APPROVED && (e.relation() == GraphStore.Relation.CONTAINS
                || e.relation() == GraphStore.Relation.PREREQUISITE)) {
            // approving a proposed edge must not close a loop with the others
            if (store.wouldLoop(e.fromId(), e.toId(), e.relation())) {
                throw new ApiException(ProblemCode.CONFLICT, "Approving this link would make a loop.");
            }
        }
        store.setEdgeStatus(id, status);
    }

    @Transactional
    public void deleteEdge(UUID id) {
        store.edge(id).orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "Link not found."));
        store.deleteEdge(id);
    }

    @Transactional
    public NodeDetail addOutcome(UUID nodeId, String code, String text, UUID by) {
        GraphStore.Node n = node(nodeId);
        if (n.kind() == GraphStore.Kind.CONCEPT) {
            throw invalid("text", "Syllabus outcomes belong to a chapter or topic.");
        }
        store.addOutcome(nodeId, blank(code), text.strip(), by);
        return detail(nodeId);
    }

    @Transactional
    public void deleteOutcome(UUID id) {
        if (!store.deleteOutcome(id)) {
            throw new ApiException(ProblemCode.NOT_FOUND, "Outcome not found.");
        }
    }

    @Transactional
    public NodeDetail addFact(UUID nodeId, String statement, UUID chunkId, UUID by) {
        GraphStore.Node n = node(nodeId);
        GraphStore.LiveChunk c = store.liveChunk(chunkId).orElseThrow(() -> invalid("chunkId",
                "Cite a piece of an approved material (find one with Material search or in this node's sources)."));
        if (!c.curriculumId().equals(n.curriculumId())) {
            throw invalid("chunkId", "The cited material is in another curriculum.");
        }
        store.addFact(nodeId, statement.strip(), c, by);
        return detail(nodeId);
    }

    @Transactional
    public void deleteFact(UUID id) {
        if (!store.deleteFact(id)) {
            throw new ApiException(ProblemCode.NOT_FOUND, "Fact not found.");
        }
    }

    @Transactional
    public int approveProposed(UUID curriculumId, UUID by) {
        return store.approveProposed(curriculumId, by);
    }

    private GraphStore.Node node(UUID id) {
        return store.node(id).orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "Node not found."));
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    static ApiException invalid(String field, String message) {
        return new ApiException(ProblemCode.VALIDATION_FAILED, "One or more fields are invalid.",
                Map.of("errors", List.of(Map.of("field", field, "message", message))));
    }

    private static ApiException stale() {
        return new ApiException(ProblemCode.CONFLICT, "Someone else changed this since you opened it. Reload and try again.");
    }
}
