package com.leenex.exam.knowledge.documents;

import java.time.Instant;
import java.util.UUID;

/**
 * One chapter (level 1), topic (2) or subtopic (3) of a file version, as found by reading and then reviewed.
 * {@code originalTitle} is what the reader found, kept when an admin renames it.
 */
public record DocumentSection(
        UUID id,
        UUID versionId,
        UUID parentId,
        int position,
        int level,
        String title,
        String originalTitle,
        Integer pageFrom,
        Integer pageTo,
        Origin origin,
        Review reviewStatus,
        UUID mergedInto,
        UUID reviewedBy,
        Instant reviewedAt,
        int version) {

    public enum Origin {
        OUTLINE, HEADING, SLIDE, MANUAL
    }

    /** MERGED: folded into another section ({@code mergedInto}); it no longer counts. */
    public enum Review {
        PROPOSED, APPROVED, REJECTED, MERGED
    }
}
