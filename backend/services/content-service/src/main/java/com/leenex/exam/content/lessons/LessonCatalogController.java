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
}
