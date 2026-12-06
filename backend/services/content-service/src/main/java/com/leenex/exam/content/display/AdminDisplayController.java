package com.leenex.exam.content.display;

import com.leenex.exam.content.lessons.LessonCatalogService;
import com.leenex.exam.platform.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** Admin → Learning → a chapter's Learning Display Settings, and Preview as a student (ADMIN only, by /api/admin/**). */
@RestController
public class AdminDisplayController {

    private final DisplayService display;
    private final LessonCatalogService lessons;

    public AdminDisplayController(DisplayService display, LessonCatalogService lessons) {
        this.display = display;
        this.lessons = lessons;
    }

    /**
     * @param mode                     SCROLL, ACCORDION, or null to use the category default
     * @param accordionSingleOpen      null to use the category default
     * @param defaultExpandedSectionId Accordion only; null = the first section
     * @param configVersion            the version you loaded (0 when nothing was stored)
     */
    public record DisplayInput(String mode, Boolean accordionSingleOpen, UUID defaultExpandedSectionId,
                               @NotNull @Min(0) Integer configVersion) {
    }

    @GetMapping("/api/admin/lessons/nodes/{nodeId}/display")
    public DisplayService.ChapterDisplay get(@PathVariable UUID nodeId) {
        return display.get(nodeId);
    }

    @PutMapping("/api/admin/lessons/nodes/{nodeId}/display")
    public DisplayService.ChapterDisplay save(@PathVariable UUID nodeId, @Valid @RequestBody DisplayInput in) {
        return display.save(nodeId, new DisplayService.DisplayInput(in.mode(), in.accordionSingleOpen(),
                in.defaultExpandedSectionId(), in.configVersion()), CurrentUser.id());
    }

    /** Back to the category's default layout. */
    @DeleteMapping("/api/admin/lessons/nodes/{nodeId}/display")
    public DisplayService.ChapterDisplay reset(@PathVariable UUID nodeId) {
        return display.reset(nodeId, CurrentUser.id());
    }

    /** The subtopic page as a student would see it, drafts included, no access check. */
    @GetMapping("/api/admin/lessons/nodes/{nodeId}/preview")
    public LessonCatalogService.SubtopicPage preview(@PathVariable UUID nodeId) {
        return lessons.preview(nodeId);
    }

    /** The newest version of each topic of a section, in any state, as the preview shows it (Learning Phase 9). */
    @GetMapping("/api/admin/lessons/nodes/{nodeId}/sections/{sectionId}/preview")
    public LessonCatalogService.SectionLessons previewSection(@PathVariable UUID nodeId, @PathVariable UUID sectionId) {
        return lessons.previewSection(nodeId, sectionId);
    }
}
