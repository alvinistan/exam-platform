package com.leenex.exam.knowledge.materials;

import com.fasterxml.jackson.annotation.JsonIgnore;
import java.time.Instant;
import java.util.UUID;

/**
 * One uploaded file of a material. Versions are never changed or removed; a new upload adds a version.
 * The storage key stays on the server.
 */
public record MaterialVersion(
        UUID id,
        int versionNo,
        @JsonIgnore String storageKey,
        String originalFilename,
        FileType fileType,
        long sizeBytes,
        String sha256,
        Processing processingStatus,
        String processingError,
        UUID uploadedBy,
        Instant uploadedAt) {

    /** Document processing (Phase 4) moves a version along; until then it stays UPLOADED. */
    public enum Processing {
        UPLOADED, QUEUED, PROCESSING, COMPLETED, FAILED
    }
}
