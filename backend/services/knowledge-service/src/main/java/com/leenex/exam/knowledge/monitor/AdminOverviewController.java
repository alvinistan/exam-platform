package com.leenex.exam.knowledge.monitor;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The AI overview (Phase 13). Administrators only (/api/admin/**). */
@RestController
public class AdminOverviewController {

    private final OverviewService overview;

    public AdminOverviewController(OverviewService overview) {
        this.overview = overview;
    }

    /** {@code days}: how many days of spending to show, 7 to 90. */
    @GetMapping("/api/admin/ai/overview")
    public OverviewService.Overview overview(@RequestParam(defaultValue = "30") int days) {
        return overview.overview(Math.max(7, Math.min(90, days)));
    }
}
