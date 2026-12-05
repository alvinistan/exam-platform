package com.leenex.exam.knowledge.ai;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * A registered model. Prices are US dollars per million tokens; a model that isn't free needs its prices set before
 * it can be used, so every call's cost can be checked against the budget.
 */
public record AiModel(UUID id, Provider provider, String model, String displayName, boolean forEmbedding,
        boolean forText, boolean free, BigDecimal inputPricePerMtok, BigDecimal outputPricePerMtok, boolean enabled,
        String notes, int version, Instant createdAt, Instant updatedAt) {

    public boolean usableFor(AiTask task) {
        return task == AiTask.EMBEDDING ? forEmbedding : forText;
    }
}
