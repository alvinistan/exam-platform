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

    public record ImportItem(@NotBlank @Size(max = 60) String externalId, @Size(max = 60) String parentExternalId,
                             @NotBlank @Size(max = 200) String title) {
    }

    public record ImportInput(UUID parentNodeId, @NotNull @Size(max = 2000) java.util.List<@NotNull @jakarta.validation.Valid ImportItem> nodes) {
    }

    /** @param parentId null = top level */
    public record MoveInput(UUID parentId, @NotNull @Min(0) Integer position) {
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
     * Creates or retitles chapters and their items from a knowledge package, matched by canonical id (knowledge-service
     * calls this with the admin's own token). Safe to repeat.
     */
    @PostMapping("/api/admin/lessons/categories/{categoryId}/tree-import")
    public TreeService.Imported importTree(@PathVariable UUID categoryId, @Valid @RequestBody ImportInput in) {
        return tree.importTree(categoryId, in.parentNodeId(), in.nodes().stream()
                .map(i -> new TreeService.ImportItem(i.externalId(), i.parentExternalId(), i.title())).toList(),
                CurrentUser.id());
    }

    @DeleteMapping("/api/admin/lessons/nodes/{nodeId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID nodeId) {
        tree.delete(nodeId, CurrentUser.id());
    }
}
