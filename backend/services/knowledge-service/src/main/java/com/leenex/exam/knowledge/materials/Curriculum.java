package com.leenex.exam.knowledge.materials;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;
import java.util.UUID;

/**
 * One subject of one exam board and level, e.g. "Cambridge International / AS &amp; A Level / Biology (9700)".
 * Materials are filed under it. {@code materialCount} counts active materials. {@code categoryId} is the catalogue's exam
 * category it belongs to (e.g. Cambridge), or null.
 */
public record Curriculum(
        UUID id,
        String board,
        String level,
        String subject,
        String subjectCode,
        UUID categoryId,
        Status status,
        long materialCount,
        int version,
        Instant createdAt,
        Instant updatedAt) {

    public enum Status {
        ACTIVE, ARCHIVED
    }

    /** "Biology (9700)" or "Biology". */
    @JsonProperty("subjectLabel")
    public String subjectLabel() {
        return subjectCode == null ? subject : subject + " (" + subjectCode + ")";
    }
}
