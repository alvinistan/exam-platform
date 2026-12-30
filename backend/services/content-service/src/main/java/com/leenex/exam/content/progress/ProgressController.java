package com.leenex.exam.content.progress;

import com.leenex.exam.content.lessons.LessonCatalogService;
import com.leenex.exam.platform.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** A signed-in student's lesson progress and bookmarks (Learning Phase 10). Always the caller's own. */
@RestController
public class ProgressController {

    public record BookmarkInput(@NotNull UUID nodeId, UUID topicId) {
    }

    private final ProgressService progress;

    public ProgressController(ProgressService progress) {
        this.progress = progress;
    }

    /** Marks a topic done for its published version (again after a newer one). */
    @PutMapping("/api/lessons/topics/{topicId}/progress")
    public ProgressService.TopicDone complete(@PathVariable UUID topicId) {
        return progress.complete(topicId, CurrentUser.id());
    }

    @DeleteMapping("/api/lessons/topics/{topicId}/progress")
    public ResponseEntity<Void> reopen(@PathVariable UUID topicId) {
        progress.reopen(topicId, CurrentUser.id());
        return ResponseEntity.noContent().build();
    }

    /** The chapter's subtopics with the student's progress on each. */
    @GetMapping("/api/lessons/chapters/{chapterId}/progress")
    public List<LessonCatalogService.NodeProgress> chapter(@PathVariable UUID chapterId) {
        return progress.chapter(chapterId, CurrentUser.id());
    }

    /** The category's chapters that have lessons, with the student's progress on each. */
    @GetMapping("/api/lessons/categories/{categoryId}/progress")
    public List<LessonCatalogService.NodeProgress> category(@PathVariable UUID categoryId) {
        return progress.category(categoryId, CurrentUser.id());
    }

    @GetMapping("/api/lessons/bookmarks")
    public List<ProgressService.Bookmark> bookmarks() {
        return progress.bookmarks(CurrentUser.id());
    }

    @PostMapping("/api/lessons/bookmarks")
    public ResponseEntity<ProgressService.Bookmark> save(@Valid @RequestBody BookmarkInput in) {
        ProgressService.Bookmark b = progress.save(in.nodeId(), in.topicId(), CurrentUser.id());
        return ResponseEntity.created(URI.create("/api/lessons/bookmarks/" + b.id())).body(b);
    }

    @DeleteMapping("/api/lessons/bookmarks/{bookmarkId}")
    public ResponseEntity<Void> remove(@PathVariable UUID bookmarkId) {
        progress.remove(bookmarkId, CurrentUser.id());
        return ResponseEntity.noContent().build();
    }
}
