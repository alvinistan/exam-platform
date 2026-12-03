package com.leenex.exam.knowledge.categories;

import com.leenex.exam.knowledge.generation.AdminGenerationController;
import com.leenex.exam.platform.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * An exam category's workspace settings (contract tag Admin exam categories). The id is the catalogue's exam category
 * id; this service keeps only settings keyed by it.
 */
@RestController
@RequestMapping("/api/admin/ai/categories/{categoryId}")
public class AdminCategoryController {

    public record SettingsInput(UUID generationModelId, UUID validationModelId, Boolean allowSameProvider,
            @Size(max = 2000) String writerInstructions, @Size(max = 2000) String checkerInstructions,
            @Size(max = 20000) String guidance) {
    }

    private final CategoryService categories;

    public AdminCategoryController(CategoryService categories) {
        this.categories = categories;
    }

    @GetMapping
    public CategoryService.Overview overview(@PathVariable UUID categoryId) {
        return categories.overview(categoryId);
    }

    public record Detached(int curricula) {
    }

    /**
     * The category is being deleted in the catalogue (catalog-service calls this first, with the admin's sign-in): its
     * curricula leave it (their books and questions stay in the library, without a category) and its AI settings go.
     */
    @PostMapping("/detach")
    public Detached detach(@PathVariable UUID categoryId) {
        return new Detached(categories.detach(categoryId, CurrentUser.id()));
    }

    /** Replaces the settings; If-Match carries the version you edited ("0" before the first save). */
    @PutMapping("/settings")
    public CategoryService.Overview save(@PathVariable UUID categoryId,
            @RequestHeader(value = "If-Match", required = false) String ifMatch, @Valid @RequestBody SettingsInput in) {
        return categories.save(categoryId, AdminGenerationController.ifMatchVersion(ifMatch),
                new CategoryService.Input(in.generationModelId(), in.validationModelId(),
                        Boolean.TRUE.equals(in.allowSameProvider()), in.writerInstructions(), in.checkerInstructions(),
                        in.guidance()),
                CurrentUser.id());
    }
}
