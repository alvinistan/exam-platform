package com.leenex.exam.content.documents;

import com.leenex.exam.platform.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Reviewing lessons (Learning Phase 9, decision D5): ADMIN or REVIEWER, by the platform's /api/review/** rule. The
 * gateway routes /api/review/lessons/** here and the rest of /api/review/** to catalog-service. Publishing is ADMIN
 * only and lives in {@link AdminDocumentController}.
 */
@RestController
@RequestMapping("/api/review/lessons")
public class LessonReviewController {

    public record NoteInput(@Size(max = 2000) String note) {
    }

    private final LessonReviewService review;

    public LessonReviewController(LessonReviewService review) {
        this.review = review;
    }

    /** Versions waiting for a review (IN_REVIEW, the default) or for publishing (APPROVED), oldest first. */
    @GetMapping("/queue")
    public LessonReviewService.Queue queue(@RequestParam(defaultValue = "IN_REVIEW") String status,
                                           @RequestParam(required = false) UUID categoryId,
                                           @RequestParam(defaultValue = "0") int page,
                                           @RequestParam(defaultValue = "25") int size) {
        return review.queue(status, categoryId, page, size);
    }

    @GetMapping("/documents/{documentId}/versions/{number}")
    public LessonReviewService.ReviewView view(@PathVariable UUID documentId, @PathVariable int number) {
        return review.view(documentId, number);
    }

    @PostMapping("/documents/{documentId}/versions/{number}/approve")
    public LessonReviewService.ReviewView approve(@PathVariable UUID documentId, @PathVariable int number,
                                                  @Valid @RequestBody(required = false) NoteInput in) {
        return review.approve(documentId, number, in == null ? null : in.note(), CurrentUser.id());
    }

    /** Back to a draft; the note says what to change. */
    @PostMapping("/documents/{documentId}/versions/{number}/send-back")
    public LessonReviewService.ReviewView sendBack(@PathVariable UUID documentId, @PathVariable int number,
                                                   @Valid @RequestBody NoteInput in) {
        return review.sendBack(documentId, number, in.note(), CurrentUser.id());
    }

    /** Final; the note gives the reason. */
    @PostMapping("/documents/{documentId}/versions/{number}/reject")
    public LessonReviewService.ReviewView reject(@PathVariable UUID documentId, @PathVariable int number,
                                                 @Valid @RequestBody NoteInput in) {
        return review.reject(documentId, number, in.note(), CurrentUser.id());
    }
}
