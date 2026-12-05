package com.leenex.exam.subscription.access;

import com.leenex.exam.subscription.entitlement.EntitlementRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Learning Phase 5 (DESIGN §4): whether a student's plan unlocks a category's paid Learn chapters. content-service asks
 * only for chapters outside the free rule; it needs a service token with scope billing.learning-access. Nothing is
 * cached here or there, so an expired or revoked plan stops access on the next page.
 */
@RestController
@PreAuthorize("hasAuthority('SCOPE_billing.learning-access')")
public class InternalLearningAccessController {

    private final EntitlementRepository entitlements;
    private final Clock clock;

    public InternalLearningAccessController(EntitlementRepository entitlements, Clock clock) {
        this.entitlements = entitlements;
        this.clock = clock;
    }

    public record DecisionInput(@NotNull UUID studentId, @NotNull UUID categoryId) {
    }

    /**
     * @param reason null when allowed; NO_PLAN (no active plan) or PLAN_EXCLUDES_LEARNING (a plan that doesn't
     *               include this category's lessons)
     * @param until  when the access that allows it ends
     */
    public record Decision(boolean allowed, String reason, OffsetDateTime until) {
    }

    @PostMapping("/internal/learning-access-decisions")
    public Decision decide(@Valid @RequestBody DecisionInput in) {
        EntitlementRepository.LearningCoverage c = entitlements.learningCoverage(in.studentId(), in.categoryId(),
                clock.instant());
        if (c.covered()) {
            return new Decision(true, null, c.until());
        }
        return new Decision(false, c.anyActive() ? "PLAN_EXCLUDES_LEARNING" : "NO_PLAN", null);
    }
}
