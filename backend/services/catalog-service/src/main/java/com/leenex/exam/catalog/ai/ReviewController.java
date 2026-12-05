package com.leenex.exam.catalog.ai;

import com.leenex.exam.catalog.support.Requests;
import com.leenex.exam.platform.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Reviewing AI-written questions (contract tag Review). ADMIN or REVIEWER; publishing is ADMIN only. */
@RestController
@RequestMapping("/api/review/ai-questions")
public class ReviewController {

    public record DecisionInput(@NotNull AiReviewService.Decision decision, @Size(max = 1000) String note) {
    }

    private final AiReviewService review;

    public ReviewController(AiReviewService review) {
        this.review = review;
    }

    @GetMapping
    public Requests.Page<AiReviewService.Item> list(@RequestParam(defaultValue = "TO_REVIEW") AiReviewService.State state,
            @RequestParam(required = false) UUID categoryId, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size) {
        Requests.checkPaging(page, size, null);
        return review.list(state, categoryId, page, size);
    }

    @GetMapping("/{questionId}")
    public AiReviewService.Detail get(@PathVariable UUID questionId) {
        return review.detail(questionId);
    }

    @PostMapping("/{questionId}/decision")
    public AiReviewService.Detail decide(@PathVariable UUID questionId, @Valid @RequestBody DecisionInput in) {
        return review.decide(CurrentUser.id(), questionId, in.decision(), in.note());
    }

    @PostMapping("/{questionId}/publish")
    public AiReviewService.Detail publish(@PathVariable UUID questionId) {
        return review.publish(CurrentUser.id(), questionId);
    }
}
