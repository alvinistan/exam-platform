package com.leenex.exam.knowledge.ai;

import java.math.BigDecimal;
import java.time.Instant;
import org.springframework.stereotype.Component;

/**
 * The cost estimate shown before a job starts, and what would stop it: a model that isn't ready, or a budget that
 * would be passed. Nothing is called or reserved; the gateway checks the budget again before every real call.
 */
@Component
public class CostCheck {

    /**
     * @param modelProblem why the model can't be used now, or null
     * @param budgetProblem why the budget would refuse the job, or null (only checked for a ready, paid model)
     */
    public record Estimate(BigDecimal costUsd, BigDecimal monthLeftUsd, BigDecimal dayLeftUsd, BigDecimal jobLimitUsd,
            String modelProblem, String budgetProblem) {
    }

    private final AiStore store;
    private final AiProviders providers;
    private final UsageStore usage;

    public CostCheck(AiStore store, AiProviders providers, UsageStore usage) {
        this.store = store;
        this.providers = providers;
        this.usage = usage;
    }

    /**
     * @param model the model chosen for the task, or null
     * @param role how the task's model is named in messages: "writing" or "checking"
     * @param noModel the message when no model is chosen
     * @param fewer what to ask for less of when the per-job budget would be passed ("questions")
     */
    public Estimate estimate(AiModel model, String role, String noModel, String fewer, int tokensIn, int tokensOut) {
        BigDecimal month = store.limit(AiStore.Scope.MONTH);
        BigDecimal day = store.limit(AiStore.Scope.DAY);
        BigDecimal jobLimit = store.limit(AiStore.Scope.JOB);
        UsageStore.Summary s = usage.summary(Instant.now());
        BigDecimal monthLeft = month.subtract(s.monthUsd()).max(BigDecimal.ZERO);
        BigDecimal dayLeft = day.subtract(s.todayUsd()).max(BigDecimal.ZERO);
        if (model == null) {
            return new Estimate(BigDecimal.ZERO, monthLeft, dayLeft, jobLimit, noModel, null);
        }
        String problem = null;
        if (!model.enabled()) {
            problem = "The " + role + " model is turned off in AI settings.";
        } else if (!providers.get(model.provider()).configured()) {
            problem = "The " + providers.get(model.provider()).displayName() + " key isn't set. Add it in AI settings → Providers.";
        } else if (!model.free() && (model.inputPricePerMtok() == null || model.outputPricePerMtok() == null)) {
            problem = "The " + role + " model has no price; enter it in AI settings.";
        }
        BigDecimal cost = AiGateway.cost(model, tokensIn, tokensOut);
        String budget = null;
        if (problem == null && !model.free()) {
            if (cost.compareTo(monthLeft) > 0) {
                budget = month.signum() == 0 ? "Paid AI calls are blocked: the monthly budget is $0."
                        : "This would pass what is left of this month's budget.";
            } else if (cost.compareTo(dayLeft) > 0) {
                budget = "This would pass what is left of today's budget.";
            } else if (cost.compareTo(jobLimit) > 0) {
                budget = "This would pass the per-job budget. Ask for fewer " + fewer + " or raise the limit.";
            }
        }
        return new Estimate(cost, monthLeft, dayLeft, jobLimit, problem, budget);
    }
}
