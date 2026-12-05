package com.leenex.exam.knowledge.documents;

import com.leenex.exam.knowledge.jobs.Job;
import com.leenex.exam.knowledge.jobs.JobContext;
import com.leenex.exam.knowledge.jobs.JobHandler;
import com.leenex.exam.knowledge.jobs.JobStore;
import com.leenex.exam.knowledge.jobs.PermanentJobFailure;
import com.leenex.exam.knowledge.materials.DocumentStorage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reading a file version as a background job ({@code DOCUMENT_PROCESSING}). Uploading a file queues it; "read again"
 * queues a new run. Each run has its own idempotency key ({@code version:<id>:run:<n>}), so asking twice for the
 * same run never reads twice, and retries reuse the same job.
 */
@Component
public class DocumentProcessing implements JobHandler {

    public static final String TYPE = "DOCUMENT_PROCESSING";

    private final DocumentStore documents;
    private final DocumentStorage storage;
    private final DocumentReader reader;
    private final JobStore jobs;
    private final JsonMapper json;
    private final TransactionTemplate tx;

    public DocumentProcessing(DocumentStore documents, DocumentStorage storage, DocumentReader reader, JobStore jobs,
            JsonMapper json, TransactionTemplate tx) {
        this.documents = documents;
        this.storage = storage;
        this.reader = reader;
        this.jobs = jobs;
        this.json = json;
        this.tx = tx;
    }

    /** Queues a reading of the version. Call inside the transaction that created the version (or a new one). */
    @Transactional
    public Job enqueue(UUID versionId, UUID by) {
        int run = documents.markQueued(versionId);
        String payload = json.writeValueAsString(new Payload(versionId.toString()));
        return jobs.enqueue(TYPE, "version:" + versionId + ":run:" + run, payload, 3, by);
    }

    record Payload(String versionId) {
    }

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public String run(JobContext context) throws IOException {
        UUID versionId = versionId(context.payload());
        DocumentStore.VersionRef v = documents.version(versionId)
                .orElseThrow(() -> new PermanentJobFailure("The file version no longer exists."));
        documents.markProcessing(versionId);

        // Read from a private copy: the library file is never opened by a parser in place.
        Path copy = Files.createTempFile("reading-", "." + v.fileType().extension());
        try {
            try (InputStream in = storage.open(v.storageKey())
                    .orElseThrow(() -> new PermanentJobFailure("The file is missing from storage."))) {
                Files.copy(in, copy, StandardCopyOption.REPLACE_EXISTING);
            }
            ExtractedDocument doc = reader.read(copy, v.fileType(), new ExtractedDocument.Context() {
                @Override
                public void progress(int done, int total) {
                    context.progress(done, total);
                }

                @Override
                public boolean cancelled() {
                    return context.cancelRequested();
                }
            });
            if (doc == null || context.cancelRequested()) {
                return null; // the runner records CANCELLED and calls onGaveUp
            }
            tx.executeWithoutResult(s -> documents.saveResult(versionId, doc));
            return json.writeValueAsString(new Result(doc.pages().size(), doc.sections().size(), doc.ocrPages(),
                    doc.unreadPages(), doc.warnings().size()));
        } finally {
            Files.deleteIfExists(copy);
        }
    }

    record Result(int pages, int sections, int ocrPages, int unreadPages, int warnings) {
    }

    /** The job ended without a result: show why on the version, so it never stays "being read". */
    @Override
    public void onGaveUp(UUID jobId, String payload, Job.Status status, String error) {
        UUID versionId = versionId(payload);
        documents.markFailed(versionId, status == Job.Status.CANCELLED ? "Reading was cancelled." : error);
    }

    private UUID versionId(String payload) {
        try {
            return UUID.fromString(json.readValue(payload, Payload.class).versionId());
        } catch (RuntimeException e) {
            throw new PermanentJobFailure("The job's input isn't valid.");
        }
    }
}
