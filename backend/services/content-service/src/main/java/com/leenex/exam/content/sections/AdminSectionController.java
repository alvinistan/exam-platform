package com.leenex.exam.content.sections;

import com.leenex.exam.platform.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Admin → Learning → sections, their overrides on tree items, and section topics (ADMIN only, by /api/admin/**). */
@RestController
public class AdminSectionController {

    private final SectionService sections;
    private final TopicService topics;

    public AdminSectionController(SectionService sections, TopicService topics) {
        this.sections = sections;
        this.topics = topics;
    }

    public record SectionInput(
            @Size(max = 40) String key,
            @NotBlank @Size(max = 60) String name,
            @Size(max = 500) String description,
            @Size(max = 40) String iconKey,
            Boolean enabled,
            Boolean studentVisible,
            @Size(max = 20) List<@NotBlank String> contentTypes,
            Integer version) {

        SectionService.SectionInput toService() {
            return new SectionService.SectionInput(key, name, description, iconKey, enabled, studentVisible,
                    contentTypes, version);
        }
    }

    public record OrderInput(@NotNull @Size(max = 100) List<@NotNull UUID> sectionIds) {
    }

    public record OverrideInput(@NotNull UUID sectionId, Boolean enabled, @Size(max = 60) String name,
                                @Min(0) Integer position) {
    }

    public record OverridesInput(@NotNull @Size(max = 100) List<@NotNull @Valid OverrideInput> overrides) {
    }

    public record TopicInput(UUID sectionId, @NotBlank @Size(max = 200) String title, @Size(max = 2000) String description,
                             Boolean enabled, Boolean studentVisible, Integer version) {

        TopicService.TopicInput toService() {
            return new TopicService.TopicInput(sectionId, title, description, enabled, studentVisible, version);
        }
    }

    public record MoveInput(@NotNull @Min(0) Integer position) {
    }

    public record CopyInput(@NotNull @Size(min = 1, max = 500) List<@NotNull UUID> targetIds) {
    }

    // ---- sections of a category

    @GetMapping("/api/admin/lessons/categories/{categoryId}/sections")
    public SectionService.CategorySections list(@PathVariable UUID categoryId) {
        return sections.list(categoryId);
    }

    @PostMapping("/api/admin/lessons/categories/{categoryId}/sections")
    @ResponseStatus(HttpStatus.CREATED)
    public SectionService.Section create(@PathVariable UUID categoryId, @Valid @RequestBody SectionInput in) {
        return sections.create(categoryId, in.toService(), CurrentUser.id());
    }

    @PutMapping("/api/admin/lessons/categories/{categoryId}/sections/order")
    public SectionService.CategorySections reorder(@PathVariable UUID categoryId, @Valid @RequestBody OrderInput in) {
        return sections.reorder(categoryId, in.sectionIds(), CurrentUser.id());
    }

    /** Adds the default sections the category doesn't have. */
    @PostMapping("/api/admin/lessons/categories/{categoryId}/sections/defaults")
    public SectionService.CategorySections addDefaults(@PathVariable UUID categoryId) {
        return sections.addDefaults(categoryId, CurrentUser.id());
    }

    @PutMapping("/api/admin/lessons/sections/{sectionId}")
    public SectionService.Section update(@PathVariable UUID sectionId, @Valid @RequestBody SectionInput in) {
        return sections.update(sectionId, in.toService(), CurrentUser.id());
    }

    @DeleteMapping("/api/admin/lessons/sections/{sectionId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID sectionId) {
        sections.delete(sectionId, CurrentUser.id());
    }

    // ---- an item's view of the sections

    @GetMapping("/api/admin/lessons/nodes/{nodeId}/sections")
    public SectionService.ItemSections forItem(@PathVariable UUID nodeId) {
        return sections.forItem(nodeId);
    }

    /** Replaces the item's own overrides; anything not listed, or equal to what it inherits, follows the items above. */
    @PutMapping("/api/admin/lessons/nodes/{nodeId}/section-overrides")
    public SectionService.ItemSections saveOverrides(@PathVariable UUID nodeId, @Valid @RequestBody OverridesInput in) {
        return sections.saveOverrides(nodeId, in.overrides().stream()
                .map(o -> new SectionService.OverrideInput(o.sectionId(), o.enabled(), o.name(), o.position()))
                .toList(), CurrentUser.id());
    }

    // ---- topics of a subtopic

    @GetMapping("/api/admin/lessons/nodes/{nodeId}/topics")
    public TopicService.ItemTopics topics(@PathVariable UUID nodeId) {
        return topics.topics(nodeId);
    }

    @PostMapping("/api/admin/lessons/nodes/{nodeId}/topics")
    @ResponseStatus(HttpStatus.CREATED)
    public TopicService.Topic createTopic(@PathVariable UUID nodeId, @Valid @RequestBody TopicInput in) {
        return topics.create(nodeId, in.toService(), CurrentUser.id());
    }

    /** Copies this item's topics to other items on the same level; titles already in a section are skipped. */
    @PostMapping("/api/admin/lessons/nodes/{nodeId}/topics/copy")
    public TopicService.Copied copyTopics(@PathVariable UUID nodeId, @Valid @RequestBody CopyInput in) {
        return topics.copy(nodeId, in.targetIds(), CurrentUser.id());
    }

    @PutMapping("/api/admin/lessons/topics/{topicId}")
    public TopicService.Topic updateTopic(@PathVariable UUID topicId, @Valid @RequestBody TopicInput in) {
        return topics.update(topicId, in.toService(), CurrentUser.id());
    }

    @PostMapping("/api/admin/lessons/topics/{topicId}/move")
    public TopicService.Topic moveTopic(@PathVariable UUID topicId, @Valid @RequestBody MoveInput in) {
        return topics.move(topicId, in.position(), CurrentUser.id());
    }

    @DeleteMapping("/api/admin/lessons/topics/{topicId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteTopic(@PathVariable UUID topicId) {
        topics.delete(topicId, CurrentUser.id());
    }
}
