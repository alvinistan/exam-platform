package com.leenex.exam.knowledge.graph;

import com.leenex.exam.knowledge.ai.AiStore;
import com.leenex.exam.knowledge.ai.AiTask;
import com.leenex.exam.knowledge.jobs.Job;
import com.leenex.exam.knowledge.retrieval.ChunkStore;
import com.leenex.exam.platform.security.CurrentUser;
import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The knowledge graph (contract tag Admin knowledge graph). */
@RestController
public class AdminGraphController {

    public record NodeInput(@NotNull UUID curriculumId, @NotNull GraphStore.Kind kind, @NotBlank @Size(max = 200) String name,
            @Size(max = 2000) String description) {
    }

    public record NodeUpdate(@NotBlank @Size(max = 200) String name, @Size(max = 2000) String description,
            @NotNull GraphStore.Status status) {
    }

    public record MergeInput(@NotEmpty @Size(max = 50) List<@NotNull UUID> sourceIds) {
    }

    public record EdgeInput(@NotNull UUID fromId, @NotNull UUID toId, @NotNull GraphStore.Relation relation) {
    }

    public record EdgeStatus(@NotNull GraphStore.Status status) {
    }

    public record OutcomeInput(@Size(max = 40) String code, @NotBlank @Size(min = 3, max = 1000) String text) {
    }

    public record FactInput(@NotBlank @Size(min = 3, max = 1000) String statement, @NotNull UUID chunkId) {
    }

    private final GraphService graph;
    private final ConceptSuggestions concepts;
    private final ChunkStore chunks;
    private final AiStore ai;

    public AdminGraphController(GraphService graph, ConceptSuggestions concepts, ChunkStore chunks, AiStore ai) {
        this.graph = graph;
        this.concepts = concepts;
        this.chunks = chunks;
        this.ai = ai;
    }

    @GetMapping("/api/admin/ai/graph")
    public GraphService.Graph graph(@RequestParam UUID curriculumId) {
        return graph.graph(curriculumId);
    }

    @PostMapping("/api/admin/ai/graph/approve-proposed")
    public Map<String, Integer> approveProposed(@RequestParam UUID curriculumId) {
        return Map.of("approved", graph.approveProposed(curriculumId, CurrentUser.id()));
    }

    @GetMapping("/api/admin/ai/graph/nodes/{id}")
    public GraphService.NodeDetail node(@PathVariable UUID id) {
        return graph.detail(id);
    }

    @PostMapping("/api/admin/ai/graph/nodes")
    @ResponseStatus(HttpStatus.CREATED)
    public GraphService.NodeDetail add(@Valid @RequestBody NodeInput in) {
        return graph.add(in.curriculumId(), in.kind(), in.name(), in.description(), CurrentUser.id());
    }

    @PutMapping("/api/admin/ai/graph/nodes/{id}")
    public GraphService.NodeDetail update(@PathVariable UUID id,
            @RequestHeader(value = "If-Match", required = false) String ifMatch, @Valid @RequestBody NodeUpdate in) {
        return graph.update(id, ifMatchVersion(ifMatch), in.name(), in.description(), in.status(), CurrentUser.id());
    }

    @PostMapping("/api/admin/ai/graph/nodes/{id}/merge")
    public GraphService.NodeDetail merge(@PathVariable UUID id, @Valid @RequestBody MergeInput in) {
        return graph.merge(id, in.sourceIds());
    }

    @PostMapping("/api/admin/ai/graph/edges")
    @ResponseStatus(HttpStatus.CREATED)
    public GraphService.NodeDetail addEdge(@Valid @RequestBody EdgeInput in) {
        return graph.addEdge(in.fromId(), in.toId(), in.relation(), CurrentUser.id());
    }

    @PutMapping("/api/admin/ai/graph/edges/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void edgeStatus(@PathVariable UUID id, @Valid @RequestBody EdgeStatus in) {
        graph.setEdgeStatus(id, in.status());
    }

    @DeleteMapping("/api/admin/ai/graph/edges/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteEdge(@PathVariable UUID id) {
        graph.deleteEdge(id);
    }

    @PostMapping("/api/admin/ai/graph/nodes/{id}/outcomes")
    @ResponseStatus(HttpStatus.CREATED)
    public GraphService.NodeDetail addOutcome(@PathVariable UUID id, @Valid @RequestBody OutcomeInput in) {
        return graph.addOutcome(id, in.code(), in.text(), CurrentUser.id());
    }

    @DeleteMapping("/api/admin/ai/graph/outcomes/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteOutcome(@PathVariable UUID id) {
        graph.deleteOutcome(id);
    }

    @PostMapping("/api/admin/ai/graph/nodes/{id}/facts")
    @ResponseStatus(HttpStatus.CREATED)
    public GraphService.NodeDetail addFact(@PathVariable UUID id, @Valid @RequestBody FactInput in) {
        return graph.addFact(id, in.statement(), in.chunkId(), CurrentUser.id());
    }

    @DeleteMapping("/api/admin/ai/graph/facts/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteFact(@PathVariable UUID id) {
        graph.deleteFact(id);
    }

    /** Asks the reading model for concepts in the material (costs money with a paid model). */
    @PostMapping("/api/admin/ai/materials/{materialId}/concepts")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Job suggestConcepts(@PathVariable UUID materialId) {
        ChunkStore.VersionInfo v = chunks.currentVersion(materialId)
                .orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "Material not found."));
        if (!v.indexable() || v.chunkedAt() == null) {
            throw new ApiException(ProblemCode.CONFLICT, "Approve and index the material first.");
        }
        if (ai.task(AiTask.EXTRACTION).model() == null) {
            throw new ApiException(ProblemCode.CONFLICT,
                    "No model is chosen for reading (Reading past papers) in AI settings. That model suggests concepts.");
        }
        return concepts.enqueue(v.versionId(), CurrentUser.id());
    }

    static int ifMatchVersion(String ifMatch) {
        if (ifMatch == null || ifMatch.isBlank()) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "If-Match header with the record version is required.");
        }
        try {
            return Integer.parseInt(ifMatch.trim().replace("W/", "").replace("\"", ""));
        } catch (NumberFormatException e) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "If-Match must be the record version.");
        }
    }
}
