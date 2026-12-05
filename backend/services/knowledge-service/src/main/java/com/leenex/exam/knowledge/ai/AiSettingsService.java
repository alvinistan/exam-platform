package com.leenex.exam.knowledge.ai;

import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import java.math.BigDecimal;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Rules for changing AI settings. */
@Service
public class AiSettingsService {

    private static final String MODEL_ID = "^[A-Za-z0-9][A-Za-z0-9._:/-]{0,127}$";

    private final AiStore store;

    public AiSettingsService(AiStore store) {
        this.store = store;
    }

    @Transactional
    public AiModel addModel(AiStore.ModelInput in) {
        check(in, null);
        return store.model(store.insertModel(in)).orElseThrow();
    }

    @Transactional
    public AiModel updateModel(UUID id, int expectedVersion, AiStore.ModelInput in) {
        AiModel before = store.model(id).orElseThrow(() -> new ApiException(ProblemCode.NOT_FOUND, "Model not found."));
        check(in, id);
        if (before.provider() != in.provider() || !before.model().equals(in.model())) {
            boolean used = store.tasks().stream().anyMatch(t -> id.equals(t.modelId()));
            if (used) {
                throw new ApiException(ProblemCode.CONFLICT,
                        "This model is chosen for a task. Add the other model as a new one instead of changing this one.");
            }
        }
        for (AiStore.TaskSetting t : store.tasks()) {
            if (id.equals(t.modelId()) && !usable(in, t.task())) {
                throw new ApiException(ProblemCode.CONFLICT, "This model is chosen for " + t.task().name().toLowerCase()
                        + ". Choose another model for that task first.");
            }
        }
        if (!store.updateModel(id, expectedVersion, in)) {
            throw stale();
        }
        return store.model(id).orElseThrow();
    }

    @Transactional
    public void updateTask(UUID by, AiTask task, int expectedVersion, UUID modelId, boolean allowSameProvider) {
        if (allowSameProvider && task != AiTask.VALIDATION) {
            throw AdminAiController.invalid("allowSameProvider", "Only validation has this choice.");
        }
        if (modelId != null) {
            AiModel m = store.model(modelId).orElseThrow(() -> AdminAiController.invalid("modelId", "Model not found."));
            if (!m.enabled()) {
                throw AdminAiController.invalid("modelId", "This model is turned off.");
            }
            if (!m.usableFor(task)) {
                throw AdminAiController.invalid("modelId", task == AiTask.EMBEDDING
                        ? "This model isn't marked as an embedding model."
                        : "This model isn't marked as a text model.");
            }
            AiTask other = task == AiTask.VALIDATION ? AiTask.GENERATION : task == AiTask.GENERATION ? AiTask.VALIDATION : null;
            if (other != null) {
                AiStore.TaskSetting o = store.task(other);
                boolean same = o.model() != null && o.model().provider() == m.provider();
                boolean allowed = task == AiTask.VALIDATION ? allowSameProvider : store.task(AiTask.VALIDATION).allowSameProvider();
                if (same && !allowed) {
                    throw AdminAiController.invalid("modelId",
                            "Validation must use a different provider from generation, so one model doesn't check its own work.");
                }
            }
        }
        if (!store.updateTask(task, expectedVersion, modelId, allowSameProvider, by)) {
            throw stale();
        }
    }

    @Transactional
    public void updateBudget(UUID by, AiStore.Scope scope, int expectedVersion, BigDecimal limit) {
        if (!store.updateBudget(scope, expectedVersion, limit.setScale(4, java.math.RoundingMode.HALF_UP), by)) {
            throw stale();
        }
    }

    private void check(AiStore.ModelInput in, UUID id) {
        if (!in.model().matches(MODEL_ID)) {
            throw AdminAiController.invalid("model", "Use the model ID exactly as the provider gives it (letters, digits, . _ : / -).");
        }
        if (!in.forEmbedding() && !in.forText()) {
            throw AdminAiController.invalid("forText", "Choose what the model is for: embeddings, text, or both.");
        }
        if (!in.free() && in.inputPricePerMtok() == null) {
            throw AdminAiController.invalid("inputPricePerMtok", "Enter the input price, or mark the model free.");
        }
        if (!in.free() && in.forText() && in.outputPricePerMtok() == null) {
            throw AdminAiController.invalid("outputPricePerMtok", "Enter the output price, or mark the model free.");
        }
        if (store.modelExists(in.provider(), in.model(), id)) {
            throw new ApiException(ProblemCode.CONFLICT, "This model is already in the list.");
        }
    }

    private static boolean usable(AiStore.ModelInput in, AiTask task) {
        return in.enabled() && (task == AiTask.EMBEDDING ? in.forEmbedding() : in.forText());
    }

    private static ApiException stale() {
        return new ApiException(ProblemCode.CONFLICT, "Someone else changed this since you opened it. Reload and try again.");
    }
}
