package com.leenex.exam.assessment.insight;

import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Administrators only (every /api/admin/** path needs ADMIN). Counts across students; no single student's data. */
@RestController
@Validated
public class AdminInsightController {

    private final TopicNeedsService needs;
    private final ExamUsage usage;

    public AdminInsightController(TopicNeedsService needs, ExamUsage usage) {
        this.needs = needs;
        this.usage = usage;
    }

    /** Attempts on these exams (catalog-service asks before deleting a category); exams without any aren't listed. */
    @GetMapping("/api/admin/progress/exam-usage")
    public List<ExamUsage.Usage> examUsage(@RequestParam @Size(max = 500) List<UUID> examIds) {
        return usage.of(examIds);
    }

    /** Which topics of a published exam need more questions, by the rules in {@link TopicNeeds}. */
    @GetMapping("/api/admin/progress/exams/{examId}/topic-needs")
    public TopicNeedsService.Report topicNeeds(@PathVariable UUID examId) {
        return needs.report(examId);
    }
}
