package com.leenex.exam.content.lessons;

import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/** The Learn area's public catalogue (ContentConfig lets visitors read it; lesson content will need a sign-in). */
@RestController
public class LessonCatalogController {

    private final LessonCatalogService lessons;

    public LessonCatalogController(LessonCatalogService lessons) {
        this.lessons = lessons;
    }

    @GetMapping("/api/lessons/categories")
    public List<LessonCatalogService.CategoryView> categories() {
        return lessons.categories();
    }

    @GetMapping("/api/lessons/categories/{categoryId}")
    public LessonCatalogService.TreeView category(@PathVariable UUID categoryId) {
        return lessons.category(categoryId);
    }

    @GetMapping("/api/lessons/chapters/{nodeId}")
    public LessonCatalogService.ChapterView chapter(@PathVariable UUID nodeId) {
        return lessons.chapter(nodeId);
    }

    /** Signed in: whether the student's plan unlocks the category's paid chapters (asked fresh every time). */
    @GetMapping("/api/lessons/categories/{categoryId}/access")
    public LessonCatalogService.CategoryAccess access(@PathVariable UUID categoryId) {
        return lessons.categoryAccess(categoryId, com.leenex.exam.platform.security.CurrentUser.id());
    }

    /** Signed in: a subtopic's page; locked chapters show titles only (DESIGN §4). */
    @GetMapping("/api/lessons/subtopics/{nodeId}")
    public LessonCatalogService.SubtopicPage subtopic(@PathVariable UUID nodeId) {
        return lessons.subtopic(nodeId, com.leenex.exam.platform.security.CurrentUser.id());
    }

    /** Signed in: one section's published lessons (Learning Phase 9); 403 SUBSCRIPTION_REQUIRED when locked. */
    @GetMapping("/api/lessons/subtopics/{nodeId}/sections/{sectionId}")
    public LessonCatalogService.SectionLessons section(@PathVariable UUID nodeId, @PathVariable UUID sectionId) {
        return lessons.sectionLessons(nodeId, sectionId, com.leenex.exam.platform.security.CurrentUser.id());
    }
}
