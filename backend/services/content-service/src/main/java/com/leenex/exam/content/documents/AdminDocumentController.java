package com.leenex.exam.content.documents;

import com.leenex.exam.platform.security.CurrentUser;
import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/**
 * Admin → Learning → Content Studio (Learning Phase 7): a topic's lesson document, its draft and its versions. ADMIN
 * only, by /api/admin/**. Saving a draft carries the draft's edit version in If-Match, so two people editing the same
 * draft can't silently overwrite each other.
 */
@RestController
public class AdminDocumentController {

    private final DocumentService documents;
    private final LessonReviewService review;

    public AdminDocumentController(DocumentService documents, LessonReviewService review) {
        this.documents = documents;
        this.review = review;
    }

    /** A note kept with a version event; required where the service says so. */
    public record NoteInput(@jakarta.validation.constraints.Size(max = 2000) String note) {
    }

    public record DraftInput(Integer fromVersion) {
    }

    @GetMapping("/api/admin/lessons/topics/{topicId}/document")
    public DocumentService.TopicDocument get(@PathVariable UUID topicId) {
        return documents.forTopic(topicId);
    }

    @GetMapping("/api/admin/lessons/nodes/{nodeId}/documents")
    public List<DocumentService.TopicState> states(@PathVariable UUID nodeId) {
        return documents.statesForNode(nodeId);
    }

    /** Opens a draft, from the published version unless {@code fromVersion} names another one. */
    @PostMapping("/api/admin/lessons/topics/{topicId}/draft")
    @ResponseStatus(HttpStatus.CREATED)
    public DocumentService.TopicDocument createDraft(@PathVariable UUID topicId,
                                                     @RequestBody(required = false) DraftInput in) {
        return documents.createDraft(topicId, in == null ? null : in.fromVersion(), CurrentUser.id());
    }

    /**
     * Saves the draft's body. If-Match: the draft's edit version you last saw. {@code generationRequestIds} names AI
     * output the editor inserted since the last save; each is confirmed with knowledge-service.
     */
    @PutMapping("/api/admin/lessons/documents/{documentId}/draft")
    public ResponseEntity<DocumentService.Version> save(@PathVariable UUID documentId,
                                                        @RequestHeader(value = "If-Match", required = false) String ifMatch,
                                                        @RequestHeader(value = "Authorization", required = false) String authorization,
                                                        @RequestBody Map<String, JsonNode> in) {
        List<UUID> generated = new java.util.ArrayList<>();
        JsonNode ids = in.get("generationRequestIds");
        if (ids != null && ids.isArray()) {
            for (JsonNode id : ids) {
                try {
                    generated.add(UUID.fromString(id.asString()));
                } catch (IllegalArgumentException e) {
                    throw new ApiException(ProblemCode.VALIDATION_FAILED, "generationRequestIds must be ids.");
                }
            }
        }
        DocumentService.Version v = documents.saveDraft(documentId, ifMatchVersion(ifMatch), in.get("body"), generated,
                authorization, CurrentUser.id());
        return ResponseEntity.ok().eTag(Integer.toString(v.editVersion())).body(v);
    }

    public record GeneratedInput(@NotNull UUID requestId, @NotNull String mode, Integer editVersion) {
    }

    /**
     * Puts AI output into the topic's lesson as a draft: NEW_DRAFT opens a draft with it, APPEND adds it to the open
     * draft (editVersion: the draft's edit version). Never publishes.
     */
    @PostMapping("/api/admin/lessons/topics/{topicId}/generated")
    public DocumentService.TopicDocument useGenerated(@PathVariable UUID topicId, @Valid @RequestBody GeneratedInput in,
                                                      @RequestHeader(value = "Authorization", required = false) String authorization) {
        return documents.useGenerated(topicId, in.requestId(), in.mode(), in.editVersion(), authorization,
                CurrentUser.id());
    }

    @DeleteMapping("/api/admin/lessons/documents/{documentId}/draft")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void discard(@PathVariable UUID documentId) {
        documents.discardDraft(documentId, CurrentUser.id());
    }

    @GetMapping("/api/admin/lessons/documents/{documentId}/versions/{number}")
    public Map<String, Object> version(@PathVariable UUID documentId, @PathVariable int number) {
        return documents.versionWithMedia(documentId, number);
    }

    // --- review and publication (Learning Phase 9); approving is under /api/review/lessons -------------------------

    /** Sends the draft for review. If-Match: the draft's edit version you last saw. */
    @PostMapping("/api/admin/lessons/documents/{documentId}/submit")
    public DocumentService.TopicDocument submit(@PathVariable UUID documentId,
                                                @RequestHeader(value = "If-Match", required = false) String ifMatch,
                                                @Valid @RequestBody(required = false) NoteInput in) {
        return review.submit(documentId, ifMatchVersion(ifMatch), in == null ? null : in.note(), CurrentUser.id());
    }

    /** Publishes an approved version; the one students saw becomes SUPERSEDED. */
    @PostMapping("/api/admin/lessons/documents/{documentId}/versions/{number}/publish")
    public DocumentService.TopicDocument publish(@PathVariable UUID documentId, @PathVariable int number,
                                                 @Valid @RequestBody(required = false) NoteInput in) {
        return review.publish(documentId, number, in == null ? null : in.note(), CurrentUser.id());
    }

    /** Shows students a version published before (SUPERSEDED or ARCHIVED) again. */
    @PostMapping("/api/admin/lessons/documents/{documentId}/versions/{number}/rollback")
    public DocumentService.TopicDocument rollBack(@PathVariable UUID documentId, @PathVariable int number,
                                                  @Valid @RequestBody(required = false) NoteInput in) {
        return review.rollBack(documentId, number, in == null ? null : in.note(), CurrentUser.id());
    }

    /** Takes the published version away from students (a note is required). */
    @PostMapping("/api/admin/lessons/documents/{documentId}/unpublish")
    public DocumentService.TopicDocument unpublish(@PathVariable UUID documentId, @Valid @RequestBody NoteInput in) {
        return review.unpublish(documentId, in.note(), CurrentUser.id());
    }

    static int ifMatchVersion(String ifMatch) {
        if (ifMatch == null || ifMatch.isBlank()) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "If-Match with the draft's edit version is required.");
        }
        String v = ifMatch.strip();
        if (v.startsWith("W/")) {
            v = v.substring(2);
        }
        try {
            return Integer.parseInt(v.replace("\"", ""));
        } catch (NumberFormatException e) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "If-Match must be the draft's edit version.");
        }
    }
}
