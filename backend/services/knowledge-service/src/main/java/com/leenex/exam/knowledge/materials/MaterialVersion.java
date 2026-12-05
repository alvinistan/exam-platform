package com.leenex.exam.knowledge.materials;

import com.fasterxml.jackson.annotation.JsonIgnore;
import java.time.Instant;
import java.util.UUID;

/**
 * One uploaded file of a material. Versions are never changed or removed; a new upload adds a version.
 * The storage key stays on the server. The page counts and warnings are filled in once the file has been read.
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
        Instant uploadedAt,
        Integer pageCount,
        Integer textPageCount,
        Integer ocrPageCount,
        Integer unreadPageCount,
        java.util.List<String> warnings,
        int processingRuns,
        Instant processedAt) {

    /** Document processing (Phase 4) moves a version along; until then it stays UPLOADED. */
    public enum Processing {
        UPLOADED, QUEUED, PROCESSING, COMPLETED, FAILED
    }
}
