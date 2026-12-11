package com.leenex.exam.knowledge.syllabus;

import com.leenex.exam.platform.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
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

/** Admin → Learning → “Make the tree from the syllabus” (ADMIN only, by the /api/admin/** rule). */
@RestController
public class AdminSyllabusController {

    private final SyllabusTreeService runs;

    public AdminSyllabusController(SyllabusTreeService runs) {
        this.runs = runs;
    }

    public record RunInput(@NotNull UUID categoryId, UUID parentNodeId, @NotNull UUID materialId,
                           @Min(1) @Max(5000) Integer pageFrom, @Min(1) @Max(5000) Integer pageTo,
                           @Size(max = 2000) String instructions) {

        SyllabusTreeService.RunInput toService() {
            return new SyllabusTreeService.RunInput(categoryId, parentNodeId, materialId, pageFrom, pageTo, instructions);
        }
    }

    public record ApplyInput(@NotNull @Size(max = 2000) List<@NotNull @Size(max = 60) String> include, Boolean keepTitles) {
    }

    /** The category's approved syllabi in the Material Library. */
    @GetMapping("/api/admin/ai/categories/{categoryId}/syllabi")
    public List<SyllabusText.Syllabus> syllabi(@PathVariable UUID categoryId) {
        return runs.syllabi(categoryId);
    }

    /** What a run would read and cost. Changes nothing. */
    @PostMapping("/api/admin/ai/syllabus-trees/plan")
    public SyllabusTreeService.Plan plan(@Valid @RequestBody RunInput in,
                                         @RequestHeader("Authorization") String authorization) {
        return runs.plan(in.toService(), authorization);
    }

    @PostMapping("/api/admin/ai/syllabus-trees")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public SyllabusTreeService.Run start(@Valid @RequestBody RunInput in,
                                         @RequestHeader("Authorization") String authorization) {
        return runs.start(in.toService(), authorization, CurrentUser.id());
    }

    @GetMapping("/api/admin/ai/syllabus-trees")
    public List<SyllabusTreeService.Run> list(@RequestParam UUID categoryId) {
        return runs.forCategory(categoryId);
    }

    @GetMapping("/api/admin/ai/syllabus-trees/{id}")
    public SyllabusTreeService.Run get(@PathVariable UUID id) {
        return runs.get(id);
    }

    /** The outline beside the lesson tree: what exists, what would match an item made by hand, what is new. */
    @GetMapping("/api/admin/ai/syllabus-trees/{id}/preview")
    public SyllabusTreeService.Preview preview(@PathVariable UUID id,
                                               @RequestHeader("Authorization") String authorization) {
        return runs.preview(id, authorization);
    }

    /** Adds the ticked chapters and subtopics as drafts. Safe to repeat. */
    @PostMapping("/api/admin/ai/syllabus-trees/{id}/apply")
    public SyllabusTreeService.Applied apply(@PathVariable UUID id, @Valid @RequestBody ApplyInput in,
                                             @RequestHeader("Authorization") String authorization) {
        return runs.apply(id, in.include(), in.keepTitles() == null || in.keepTitles(), authorization,
                CurrentUser.id());
    }

    @PostMapping("/api/admin/ai/syllabus-trees/{id}/cancel")
    public SyllabusTreeService.Run cancel(@PathVariable UUID id) {
        return runs.cancel(id);
    }
}
