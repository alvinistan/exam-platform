package com.leenex.exam.knowledge.retrieval;

import com.leenex.exam.knowledge.ai.AiGateway;
import com.leenex.exam.knowledge.ai.AiModel;
import com.leenex.exam.knowledge.jobs.Job;
import com.leenex.exam.knowledge.jobs.JobContext;
import com.leenex.exam.knowledge.jobs.JobHandler;
import com.leenex.exam.knowledge.jobs.JobStore;
import com.leenex.exam.knowledge.jobs.PermanentJobFailure;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Splits an approved material's current version into search chunks ({@code INDEXING}). Approving a material queues
 * it. No AI is used: keyword search works as soon as this finishes. If an embedding model is set up, an
 * {@code EMBEDDING} job is queued next.
 */
@Component
public class Indexing implements JobHandler {

    public static final String TYPE = "INDEXING";

    private final ChunkStore chunks;
    private final JobStore jobs;
    private final Embedding embedding;
    private final AiGateway ai;
    private final JsonMapper json;
    private final TransactionTemplate tx;

    public Indexing(ChunkStore chunks, JobStore jobs, Embedding embedding, AiGateway ai, JsonMapper json,
            TransactionTemplate tx) {
        this.chunks = chunks;
        this.jobs = jobs;
        this.embedding = embedding;
        this.ai = ai;
        this.json = json;
        this.tx = tx;
    }

    record Payload(String versionId) {
    }

    record Result(int chunks, String embeddingJobId) {
    }

    /** Queues indexing of the version. {@code reason} makes the key unique per approval or request. */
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
        ChunkStore.VersionInfo v = chunks.version(versionId)
                .orElseThrow(() -> new PermanentJobFailure("The file version no longer exists."));
        if (!v.indexable()) {
            // Approval was taken away (or a newer version uploaded) before this ran: nothing to index.
            return json.writeValueAsString(new Result(0, null));
        }
        List<Chunker.Piece> pieces = Chunker.split(chunks.pages(versionId), chunks.approvedSections(versionId));
        int n = tx.execute(s -> chunks.replace(versionId, pieces));
        String embeddingJob = null;
        Optional<AiModel> model = ai.embeddingModel();
        if (model.isPresent() && n > 0) {
            embeddingJob = embedding.enqueue(versionId, model.get().id(), "indexed:" + context.jobId(), null).id().toString();
        }
        return json.writeValueAsString(new Result(n, embeddingJob));
    }
}
