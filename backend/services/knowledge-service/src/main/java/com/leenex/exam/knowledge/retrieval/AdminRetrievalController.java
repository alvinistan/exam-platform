package com.leenex.exam.knowledge.retrieval;

import com.leenex.exam.knowledge.ai.AiGateway;
import com.leenex.exam.knowledge.ai.AiModel;
import com.leenex.exam.knowledge.jobs.Job;
import com.leenex.exam.platform.security.CurrentUser;
import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** The search index of approved materials, and a test search with evidence (contract tag Admin retrieval). */
@RestController
public class AdminRetrievalController {

    public record SearchInput(@NotBlank @Size(max = 500) String query, UUID curriculumId, UUID materialId, UUID nodeId,
            @Min(1) @Max(20) Integer limit) {
    }

    public record IndexStatus(UUID materialId, int versionNo, boolean approved, Instant chunkedAt, int chunks,
            int embedded, int embeddedWithOtherModel, String embeddingModel, boolean canEmbed) {
    }

    public record Queued(int queued, List<Job> jobs) {
    }

    private final HybridSearch search;
    private final ChunkStore chunks;
    private final Indexing indexing;
    private final Embedding embedding;
    private final AiGateway ai;

    public AdminRetrievalController(HybridSearch search, ChunkStore chunks, Indexing indexing, Embedding embedding,
            AiGateway ai) {
        this.search = search;
        this.chunks = chunks;
        this.indexing = indexing;
        this.embedding = embedding;
        this.ai = ai;
    }

    @PostMapping("/api/admin/ai/retrieval/search")
    public HybridSearch.Result search(@Valid @RequestBody SearchInput in) {
        return search.search(new HybridSearch.Query(in.query().strip(), in.curriculumId(), in.materialId(), in.nodeId(),
                in.limit() == null ? 10 : in.limit()));
    }

    @GetMapping("/api/admin/ai/materials/{materialId}/index")
    public IndexStatus status(@PathVariable UUID materialId) {
        ChunkStore.VersionInfo v = current(materialId);
        Optional<AiModel> model = ai.embeddingModel();
        ChunkStore.Stats s = chunks.stats(v.versionId(), model.map(AiModel::id).orElse(null));
        return new IndexStatus(materialId, v.versionNo(), v.approved(), v.chunkedAt(), s.chunks(),
                model.isPresent() ? s.embedded() : 0, model.isPresent() ? s.embeddedWithOtherModel() : s.embedded() + s.embeddedWithOtherModel(),
                model.map(AiModel::displayName).orElse(null), model.isPresent() && v.indexable() && s.chunks() > 0);
    }

    /** Splits the current version into chunks again. 409 unless the material is approved. */
    @PostMapping("/api/admin/ai/materials/{materialId}/index")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Job reindex(@PathVariable UUID materialId) {
        ChunkStore.VersionInfo v = current(materialId);
        if (!v.indexable()) {
            throw new ApiException(ProblemCode.CONFLICT, "Only an approved, active material can be searched. Approve it first.");
        }
        return indexing.enqueue(v.versionId(), "request:" + UUID.randomUUID(), CurrentUser.id());
    }

    /** Makes the missing embeddings with the current embedding model. */
    @PostMapping("/api/admin/ai/materials/{materialId}/embed")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Job embed(@PathVariable UUID materialId) {
        ChunkStore.VersionInfo v = current(materialId);
        AiModel model = ai.embeddingModel().orElseThrow(() -> new ApiException(ProblemCode.CONFLICT,
                "No embedding model is set up. Choose one in AI settings (its provider's key must be set)."));
        if (!v.indexable() || v.chunkedAt() == null) {
            throw new ApiException(ProblemCode.CONFLICT, "Approve and index the material first.");
        }
        return embedding.enqueue(v.versionId(), model.id(), "request:" + UUID.randomUUID(), CurrentUser.id());
    }

    /** Queues embeddings for every approved material that is missing some, e.g. after choosing a new model. */
    @PostMapping("/api/admin/ai/retrieval/embed-all")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Queued embedAll() {
        AiModel model = ai.embeddingModel().orElseThrow(() -> new ApiException(ProblemCode.CONFLICT,
                "No embedding model is set up. Choose one in AI settings (its provider's key must be set)."));
        List<Job> jobs = new ArrayList<>();
        String batch = "all:" + UUID.randomUUID();
        for (UUID versionId : chunks.indexableVersions()) {
            if (chunks.countNeedingEmbedding(versionId, model.id()) > 0) {
                jobs.add(embedding.enqueue(versionId, model.id(), batch, CurrentUser.id()));
            }
        }
        return new Queued(jobs.size(), jobs);
    }

    private ChunkStore.VersionInfo current(UUID materialId) {
        return chunks.currentVersion(materialId)
                .orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "Material not found."));
    }
}
