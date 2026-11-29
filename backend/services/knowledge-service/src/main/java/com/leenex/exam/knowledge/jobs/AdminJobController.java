package com.leenex.exam.knowledge.jobs;

import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Background jobs for administrators: list, inspect, cancel and retry (contract tag Admin AI jobs). Jobs are created
 * by the features that need them (document processing, generation, ...), never directly through this API.
 * {@code /api/admin/**} already requires the ADMIN role (platform security baseline).
 */
@RestController
@RequestMapping("/api/admin/ai/jobs")
public class AdminJobController {

    private static final Set<Integer> PAGE_SIZES = Set.of(10, 25, 50, 100);

    public record PageMeta(int page, int size, long totalElements, int totalPages) {
    }

    public record JobPage(List<Job> items, PageMeta page) {
    }

    private final JobStore store;
    private final JobRunner runner;

    public AdminJobController(JobStore store, JobRunner runner) {
        this.store = store;
        this.runner = runner;
    }

    @GetMapping
    public JobPage list(@RequestParam(required = false) String status, @RequestParam(required = false) String type,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) {
        if (page < 0 || page > 10_000 || !PAGE_SIZES.contains(size)) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "page must be 0 or more; size one of 10, 25, 50, 100.");
        }
        Job.Status s = parseStatus(status);
        if (type != null && !type.matches("[A-Z][A-Z0-9_]{1,63}")) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "type must be a job type such as DOCUMENT_PROCESSING.");
        }
        long total = store.count(s, type);
        return new JobPage(store.list(s, type, page, size),
                new PageMeta(page, size, total, (int) ((total + size - 1) / size)));
    }

    @GetMapping("/{jobId}")
    public Job get(@PathVariable UUID jobId) {
        return store.find(jobId).orElseThrow(AdminJobController::notFound);
    }

    /** A queued job is cancelled at once; a running job is asked to stop and ends as soon as its handler allows. */
    @PostMapping("/{jobId}/cancel")
    public Job cancel(@PathVariable UUID jobId) {
        Job job = store.cancel(jobId).orElseThrow(() -> store.find(jobId).isPresent()
                ? new ApiException(ProblemCode.CONFLICT, "This job has already finished.")
                : notFound());
        runner.cancelledBeforeStart(job);
        return job;
    }

    /** Runs a failed or cancelled job again, as the same job, so no work is duplicated. */
    @PostMapping("/{jobId}/retry")
    public Job retry(@PathVariable UUID jobId) {
        return store.retry(jobId).orElseThrow(() -> store.find(jobId).isPresent()
                ? new ApiException(ProblemCode.CONFLICT, "Only failed or cancelled jobs can be retried.")
                : notFound());
    }

    private static Job.Status parseStatus(String status) {
        if (status == null || status.isBlank()) {
            return null;
        }
        try {
            return Job.Status.valueOf(status);
        } catch (IllegalArgumentException e) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED,
                    "status must be one of QUEUED, RUNNING, SUCCEEDED, FAILED, CANCELLED.");
        }
    }

    private static ApiException notFound() {
        return new ApiException(ProblemCode.NOT_FOUND, "Job not found.");
    }
}
