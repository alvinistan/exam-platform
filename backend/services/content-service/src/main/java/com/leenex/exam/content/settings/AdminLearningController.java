package com.leenex.exam.content.settings;

import com.leenex.exam.platform.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Admin → Learning: per-category settings and tree levels (ADMIN only, by the /api/admin/** rule). */
@RestController
@RequestMapping("/api/admin/lessons/categories")
public class AdminLearningController {

    private final LearningSettingsService settings;

    public AdminLearningController(LearningSettingsService settings) {
        this.settings = settings;
    }

    public record SettingsInput(
            @NotNull Boolean enabled,
            @NotNull @Min(0) @Max(50) Integer freeChapterCount,
            @NotNull @Pattern(regexp = "SCROLL|ACCORDION|TABS") String defaultDisplayMode,
            @NotNull Boolean defaultAccordionSingleOpen,
            Integer version) {
    }

    public record LevelInput(
            @NotBlank @Size(max = 40) @Pattern(regexp = "^[a-z0-9]+(-[a-z0-9]+)*$") String key,
            @NotBlank @Size(max = 60) String name,
            @NotBlank @Size(max = 60) String pluralName) {
    }

    public record LevelsInput(
            @NotNull @Size(min = 1, max = LearningSettingsService.MAX_LEVELS) List<@NotNull @Valid LevelInput> levels,
            @NotBlank String chapterLevel) {
    }

    @GetMapping
    public List<LearningSettingsService.Settings> list() {
        return settings.list();
    }

    @GetMapping("/{categoryId}/settings")
    public LearningSettingsService.Settings get(@PathVariable UUID categoryId) {
        return settings.get(categoryId);
    }

    @PutMapping("/{categoryId}/settings")
    public LearningSettingsService.Settings save(@PathVariable UUID categoryId, @Valid @RequestBody SettingsInput in) {
        return settings.save(categoryId, new LearningSettingsService.SettingsInput(in.enabled(), in.freeChapterCount(),
                in.defaultDisplayMode(), in.defaultAccordionSingleOpen(), in.version()), CurrentUser.id());
    }

    @GetMapping("/{categoryId}/levels")
    public LearningSettingsService.Levels levels(@PathVariable UUID categoryId) {
        return settings.levels(categoryId);
    }

    @PutMapping("/{categoryId}/levels")
    public LearningSettingsService.Levels saveLevels(@PathVariable UUID categoryId, @Valid @RequestBody LevelsInput in) {
        List<LearningSettingsService.LevelInput> levels = in.levels().stream()
                .map(l -> new LearningSettingsService.LevelInput(l.key(), l.name(), l.pluralName())).toList();
        return settings.saveLevels(categoryId, levels, in.chapterLevel(), CurrentUser.id());
    }

    /** What Learning holds for a category; catalog-service asks before deleting the category. */
    @GetMapping("/{categoryId}/usage")
    public LearningSettingsService.Usage usage(@PathVariable UUID categoryId) {
        return settings.usage(categoryId);
    }

    /** Removes the category's Learning data; catalog-service calls this just before deleting the category. */
    @PostMapping("/{categoryId}/purge")
    public LearningSettingsService.Usage purge(@PathVariable UUID categoryId) {
        return settings.purge(categoryId, CurrentUser.id());
    }
}
