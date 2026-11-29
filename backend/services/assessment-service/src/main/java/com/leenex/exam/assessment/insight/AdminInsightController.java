package com.leenex.exam.assessment.insight;

import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** Administrators only (every /api/admin/** path needs ADMIN). Counts across students; no single student's data. */
@RestController
public class AdminInsightController {

    private final TopicNeedsService needs;

    public AdminInsightController(TopicNeedsService needs) {
        this.needs = needs;
    }

    /** Which topics of a published exam need more questions, by the rules in {@link TopicNeeds}. */
    @GetMapping("/api/admin/progress/exams/{examId}/topic-needs")
    public TopicNeedsService.Report topicNeeds(@PathVariable UUID examId) {
        return needs.report(examId);
    }
}
