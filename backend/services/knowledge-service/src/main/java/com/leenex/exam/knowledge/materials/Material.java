package com.leenex.exam.knowledge.materials;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * An educational material in the library: its details, plus every uploaded version of its file (newest first in
 * {@code versions}, which list views leave empty). {@code current} is the version in use.
 */
public record Material(
        UUID id,
        UUID curriculumId,
        String title,
        Type type,
        String author,
        String publisher,
        String edition,
        Integer publicationYear,
        String source,
        String licence,
        String notes,
        Status status,
        Approval approvalStatus,
        int currentVersionNo,
        MaterialVersion current,
        List<MaterialVersion> versions,
        int version,
        UUID createdBy,
        Instant createdAt,
        Instant updatedAt,
        UUID approvedBy,
        Instant approvedAt,
        String reviewNote) {

    public enum Type {
        TEXTBOOK, NOTES, SYLLABUS, PAST_PAPER, MODEL_PAPER, MARK_SCHEME, ANSWER_SCRIPT, QUESTION_BANK, IMAGE, OTHER
    }

    public enum Status {
        ACTIVE, ARCHIVED
    }

    /** Only APPROVED material may be used for official question generation. Approval comes with processing. */
    public enum Approval {
        PENDING, APPROVED, REJECTED
    }

    Material withVersions(List<MaterialVersion> all) {
        return new Material(id, curriculumId, title, type, author, publisher, edition, publicationYear, source, licence,
                notes, status, approvalStatus, currentVersionNo, current, all, version, createdBy, createdAt,
                updatedAt, approvedBy, approvedAt, reviewNote);
    }
}
