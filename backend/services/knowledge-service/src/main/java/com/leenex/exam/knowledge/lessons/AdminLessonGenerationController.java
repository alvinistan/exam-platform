package com.leenex.exam.knowledge.lessons;

import com.leenex.exam.platform.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Admin → Learning → Content Studio → Generate (Learning Phase 8). ADMIN only, by /api/admin/**. The topic and its
 * tree are read from content-service with the admin's own token. content-service reads a request back the same way
 * when its output goes into a draft.
 */
@RestController
public class AdminLessonGenerationController {

    private final LessonGenerationService generations;

    public AdminLessonGenerationController(LessonGenerationService generations) {
        this.generations = generations;
    }

    public record PlanInput(@NotNull UUID topicId, String qualification) {
    }

    public record StartInput(@NotNull UUID topicId, String qualification, Boolean confirmReuse) {
    }

    /** A subtopic, chapter or subject: every section of every subtopic in it. */
    public record NodeInput(@NotNull UUID categoryId, @NotNull UUID nodeId, String qualification, Boolean rewrite) {
    }

    /** What generating this topic would use and cost, and anything that blocks it. Changes nothing. */
    @PostMapping("/api/admin/ai/lesson-generations/plan")
    public LessonGenerationService.Plan plan(@Valid @RequestBody PlanInput in,
                                             @RequestHeader("Authorization") String authorization) {
        return generations.plan(in.topicId(), in.qualification(), authorization);
    }

    @PostMapping("/api/admin/ai/lesson-generations")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public LessonGenerationService.Batch start(@Valid @RequestBody StartInput in,
                                               @RequestHeader("Authorization") String authorization) {
        return generations.start(in.topicId(), in.qualification(), Boolean.TRUE.equals(in.confirmReuse()),
                authorization, CurrentUser.id());
    }

    /** What writing every section of the item would use and cost, item by item. Changes nothing. */
    @PostMapping("/api/admin/ai/lesson-generations/node-plan")
    public LessonGenerationService.NodePlan planNode(@Valid @RequestBody NodeInput in,
                                                     @RequestHeader("Authorization") String authorization) {
        return generations.planNode(in.categoryId(), in.nodeId(), in.qualification(), Boolean.TRUE.equals(in.rewrite()),
                authorization);
    }

    /** Adds missing topics and queues the writing of every section that can be written; the output becomes drafts. */
    @PostMapping("/api/admin/ai/lesson-generations/node")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public LessonGenerationService.NodeBatch startNode(@Valid @RequestBody NodeInput in,
                                                       @RequestHeader("Authorization") String authorization) {
        return generations.startNode(in.categoryId(), in.nodeId(), in.qualification(), Boolean.TRUE.equals(in.rewrite()),
                authorization, CurrentUser.id());
    }

    /** A topic's latest requests, or a batch's requests. */
    @GetMapping("/api/admin/ai/lesson-generations")
    public List<LessonGenerationService.Request> list(@RequestParam(required = false) UUID topicId,
                                                      @RequestParam(required = false) UUID batchId) {
        if ((topicId == null) == (batchId == null)) {
            throw new com.leenex.exam.platform.web.ApiException(com.leenex.exam.platform.web.ProblemCode.VALIDATION_FAILED,
                    "Give a topicId or a batchId.");
        }
        return topicId != null ? generations.forTopic(topicId) : generations.forBatch(batchId);
    }

    @GetMapping("/api/admin/ai/lesson-generations/{id}")
    public LessonGenerationService.Request get(@PathVariable UUID id) {
        return generations.get(id);
    }

    /** The exact texts the model was given. */
    @GetMapping("/api/admin/ai/lesson-generations/{id}/prompt")
    public Map<String, Object> prompt(@PathVariable UUID id) {
        return generations.prompt(id);
    }

    @PostMapping("/api/admin/ai/lesson-generations/{id}/cancel")
    public LessonGenerationService.Request cancel(@PathVariable UUID id) {
        return generations.cancel(id);
    }
}
