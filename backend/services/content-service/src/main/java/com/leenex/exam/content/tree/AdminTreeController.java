package com.leenex.exam.content.tree;

import com.leenex.exam.platform.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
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

/** Admin → Learning → tree builder (ADMIN only, by the /api/admin/** rule). */
@RestController
public class AdminTreeController {

    private final TreeService tree;

    public AdminTreeController(TreeService tree) {
        this.tree = tree;
    }

    public record CreateInput(
            UUID parentId,
            @NotBlank @Size(max = 200) String title,
            @Size(max = 80) String slug,
            @Size(max = 2000) String description,
            @Size(max = 60) String externalId) {
    }

    public record UpdateInput(
            @NotNull Integer version,
            @NotBlank @Size(max = 200) String title,
            @Size(max = 80) String slug,
            @Size(max = 2000) String description,
            @Size(max = 60) String externalId,
            @NotNull @Pattern(regexp = "DRAFT|PUBLISHED|HIDDEN|ARCHIVED") String state,
            Boolean freeOverride) {
    }

    /**
     * @param description set on new items, and on existing ones that have none
     * @param nodeId      an existing item without an id to give this id to (it keeps its place and children), so
     *                    items made by hand are matched instead of added again
     */
    public record ImportItem(@NotBlank @Size(max = 60) String externalId, @Size(max = 60) String parentExternalId,
                             @NotBlank @Size(max = 200) String title, @Size(max = 2000) String description,
                             UUID nodeId) {
    }

    /** @param keepTitles items that exist keep their own titles (default: they take the imported ones) */
    public record ImportInput(UUID parentNodeId, @NotNull @Size(max = 2000) java.util.List<@NotNull @jakarta.validation.Valid ImportItem> nodes,
                              Boolean keepTitles) {
    }

    /** @param parentId null = top level */
    public record MoveInput(UUID parentId, @NotNull @Min(0) Integer position) {
    }

    public record PartInput(@NotBlank @Size(max = 200) String title,
                            @NotNull @Size(max = 500) java.util.List<@NotNull UUID> chapterIds) {
    }

    public record SubjectInput(@NotNull UUID subjectId,
                               @NotNull @Size(min = 1, max = 10) java.util.List<@NotNull @Valid PartInput> parts) {
    }

    public record DivideInput(@NotBlank @Size(max = 60) String levelName, @NotBlank @Size(max = 60) String levelPlural,
                              @NotNull @Size(min = 1, max = 200) java.util.List<@NotNull @Valid SubjectInput> subjects) {
    }

    /** Divides subjects into parts, such as AS Level and A Level, keeping every chapter's id and lessons. */
    @PostMapping("/api/admin/lessons/categories/{categoryId}/parts")
    public TreeService.AdminTree divide(@PathVariable UUID categoryId, @Valid @RequestBody DivideInput in) {
        return tree.divideSubjects(categoryId, in.levelName(), in.levelPlural(), in.subjects().stream()
                .map(s -> new TreeService.SubjectParts(s.subjectId(), s.parts().stream()
                        .map(p -> new TreeService.Part(p.title(), p.chapterIds())).toList())).toList(), CurrentUser.id());
    }

    @GetMapping("/api/admin/lessons/categories/{categoryId}/tree")
    public TreeService.AdminTree tree(@PathVariable UUID categoryId) {
        return tree.tree(categoryId);
    }

    @PostMapping("/api/admin/lessons/categories/{categoryId}/nodes")
    @ResponseStatus(HttpStatus.CREATED)
    public Node create(@PathVariable UUID categoryId, @Valid @RequestBody CreateInput in) {
        return tree.create(categoryId, new TreeService.CreateInput(in.parentId(), in.title(), in.slug(), in.description(),
                in.externalId()), CurrentUser.id());
    }

    @PutMapping("/api/admin/lessons/nodes/{nodeId}")
    public Node update(@PathVariable UUID nodeId, @Valid @RequestBody UpdateInput in) {
        return tree.update(nodeId, new TreeService.UpdateInput(in.version(), in.title(), in.slug(), in.description(),
                in.externalId(), in.state(), in.freeOverride()), CurrentUser.id());
    }

    @PostMapping("/api/admin/lessons/nodes/{nodeId}/move")
    public Node move(@PathVariable UUID nodeId, @Valid @RequestBody MoveInput in) {
        return tree.move(nodeId, in.parentId(), in.position(), CurrentUser.id());
    }

    /**
     * Creates or retitles chapters and their items from a knowledge package or a syllabus, matched by canonical id
     * (knowledge-service calls this with the admin's own token). Safe to repeat.
     */
    @PostMapping("/api/admin/lessons/categories/{categoryId}/tree-import")
    public TreeService.Imported importTree(@PathVariable UUID categoryId, @Valid @RequestBody ImportInput in) {
        return tree.importTree(categoryId, in.parentNodeId(), in.nodes().stream()
                .map(i -> new TreeService.ImportItem(i.externalId(), i.parentExternalId(), i.title(), i.description(),
                        i.nodeId())).toList(), Boolean.TRUE.equals(in.keepTitles()), CurrentUser.id());
    }

    @DeleteMapping("/api/admin/lessons/nodes/{nodeId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID nodeId) {
        tree.delete(nodeId, CurrentUser.id());
    }
}
