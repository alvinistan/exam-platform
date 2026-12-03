package com.leenex.exam.knowledge.categories;

import com.leenex.exam.knowledge.ai.AiModel;
import com.leenex.exam.knowledge.ai.AiStore;
import com.leenex.exam.knowledge.ai.AiTask;
import com.leenex.exam.knowledge.generation.GenerationService;
import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * An exam category as a workspace: its own models for writing and checking questions (else the site-wide ones), notes
 * for the writer and the checker, guidance for admins, and how much is filed under it.
 */
@Service
public class CategoryService {

    /** The model a task will use in this category, and whether the category chose it. */
    public record Effective(AiModel model, boolean fromCategory) {
    }

    public record Overview(CategoryStore.Settings settings, Effective generation, Effective validation,
            CategoryStore.Counts counts) {
    }

    public record Input(UUID generationModelId, UUID validationModelId, boolean allowSameProvider,
            String writerInstructions, String checkerInstructions, String guidance) {
    }

    private final CategoryStore store;
    private final AiStore ai;

    public CategoryService(CategoryStore store, AiStore ai) {
        this.store = store;
        this.ai = ai;
    }

    public Overview overview(UUID categoryId) {
        AiStore.Choice g = ai.choice(AiTask.GENERATION, categoryId);
        AiStore.Choice v = ai.choice(AiTask.VALIDATION, categoryId);
        return new Overview(store.settings(categoryId), new Effective(g.model(), g.fromCategory()),
                new Effective(v.model(), v.fromCategory()), store.counts(categoryId));
    }

    /** Curricula leave the category and its settings go; returns how many curricula left it. Safe to repeat. */
    @Transactional
    public int detach(UUID categoryId, UUID by) {
        int curricula = store.detach(categoryId);
        org.slf4j.LoggerFactory.getLogger(CategoryService.class)
                .info("Category {} deleted in the catalogue by {}: {} curricula left it", categoryId, by, curricula);
        return curricula;
    }

    @Transactional
    public Overview save(UUID categoryId, int expectedVersion, Input in, UUID by) {
        AiModel gen = textModel(in.generationModelId(), "generationModelId");
        AiModel val = textModel(in.validationModelId(), "validationModelId");
        AiModel writer = gen != null ? gen : ai.task(AiTask.GENERATION).model();
        AiModel checker = val != null ? val : ai.task(AiTask.VALIDATION).model();
        boolean allowSame = val != null && in.allowSameProvider();
        boolean allowed = val != null ? allowSame : ai.task(AiTask.VALIDATION).allowSameProvider();
        if (writer != null && checker != null) {
            if (writer.id().equals(checker.id())) {
                throw GenerationService.invalid(val != null ? "validationModelId" : "generationModelId",
                        "Questions can't be checked by the model that writes them. Choose different models.");
            }
            if (writer.provider() == checker.provider() && !allowed) {
                throw GenerationService.invalid(val != null ? "validationModelId" : "generationModelId",
                        "The checking model must come from a different provider from the writing model, unless you allow"
                                + " the same provider.");
            }
        }
        CategoryStore.Settings s = new CategoryStore.Settings(categoryId, in.generationModelId(), in.validationModelId(),
                allowSame, text(in.writerInstructions()), text(in.checkerInstructions()), text(in.guidance()), 0, by, null);
        if (!store.save(s, expectedVersion, by)) {
            throw new ApiException(ProblemCode.CONFLICT, "Someone else changed this since you opened it. Reload and try again.");
        }
        return overview(categoryId);
    }

    private AiModel textModel(UUID id, String field) {
        if (id == null) {
            return null;
        }
        AiModel m = ai.model(id).orElseThrow(() -> GenerationService.invalid(field, "Model not found."));
        if (!m.enabled()) {
            throw GenerationService.invalid(field, "This model is turned off.");
        }
        if (!m.usableFor(AiTask.GENERATION)) {
            throw GenerationService.invalid(field, "This model isn't marked as a text model.");
        }
        return m;
    }

    private static String text(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
