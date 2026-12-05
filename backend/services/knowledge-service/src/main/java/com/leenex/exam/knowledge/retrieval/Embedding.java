package com.leenex.exam.knowledge.retrieval;

import com.leenex.exam.knowledge.ai.AiCallException;
import com.leenex.exam.knowledge.ai.AiGateway;
import com.leenex.exam.knowledge.ai.AiUnavailable;
import com.leenex.exam.knowledge.jobs.Job;
import com.leenex.exam.knowledge.jobs.JobContext;
import com.leenex.exam.knowledge.jobs.JobHandler;
import com.leenex.exam.knowledge.jobs.JobStore;
import com.leenex.exam.knowledge.jobs.PermanentJobFailure;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Makes embeddings for a version's chunks with one model ({@code EMBEDDING}), in batches, through {@link AiGateway}
 * so every batch is budget-checked and recorded. Saved batches are kept when the job stops, so a retry only does
 * what is left. When the budget or settings stop it, the job fails with the reason and waits for an admin; it never
 * moves to another model.
 */
@Component
public class Embedding implements JobHandler {

    public static final String TYPE = "EMBEDDING";
    static final int BATCH = 32;

    private final ChunkStore chunks;
    private final JobStore jobs;
    private final AiGateway ai;
    private final JsonMapper json;

    public Embedding(ChunkStore chunks, JobStore jobs, AiGateway ai, JsonMapper json) {
        this.chunks = chunks;
        this.jobs = jobs;
        this.ai = ai;
        this.json = json;
    }

    record Payload(String versionId, String modelId) {
    }

    record Result(int embedded) {
    }

    public Job enqueue(UUID versionId, UUID modelId, String reason, UUID by) {
        return jobs.enqueue(TYPE, "version:" + versionId + ":model:" + modelId + ":" + reason,
                json.writeValueAsString(new Payload(versionId.toString(), modelId.toString())), 5, by);
    }

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public String run(JobContext context) throws Exception {
        var p = json.readTree(context.payload());
        UUID versionId = UUID.fromString(p.path("versionId").asString());
        UUID modelId = UUID.fromString(p.path("modelId").asString());
        if (ai.embeddingModel().map(m -> !m.id().equals(modelId)).orElse(true)) {
            throw new PermanentJobFailure("The embedding model was changed or turned off after this job was queued. "
                    + "Use \"Make embeddings\" again.");
        }
        ChunkStore.VersionInfo v = chunks.version(versionId)
                .orElseThrow(() -> new PermanentJobFailure("The file version no longer exists."));
        if (!v.indexable()) {
            return json.writeValueAsString(new Result(0));
        }
        int total = chunks.countNeedingEmbedding(versionId, modelId);
        int done = 0;
        context.progress(0, total);
        while (!context.cancelRequested()) {
            List<ChunkStore.Pending> batch = chunks.needingEmbedding(versionId, modelId, BATCH);
            if (batch.isEmpty()) {
                break;
            }
            List<String> texts = new ArrayList<>();
            for (ChunkStore.Pending c : batch) {
                // The material and section name give each piece its context; the stored chunk text stays as read.
                texts.add(c.context() + "\n\n" + c.text());
            }
            List<float[]> vectors;
            try {
                vectors = ai.embed(texts, context.jobId());
            } catch (AiUnavailable e) {
                throw new PermanentJobFailure(e.getMessage() + " " + done + " of " + total + " pieces were done.");
            } catch (AiCallException e) {
                if (e.retryable()) {
                    throw new IllegalStateException(e.getMessage(), e);
                }
                throw new PermanentJobFailure(e.getMessage());
            }
            for (int i = 0; i < batch.size(); i++) {
                chunks.saveEmbedding(batch.get(i).id(), vectors.get(i), modelId);
            }
            done += batch.size();
            context.progress(done, total);
        }
        return json.writeValueAsString(new Result(done));
    }
}
