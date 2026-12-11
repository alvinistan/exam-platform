package com.leenex.exam.knowledge.ai;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The only way the service calls an AI model (ADR-019). For every call it:
 * <ol>
 * <li>uses the model chosen for the task in the settings (never another one);</li>
 * <li>estimates the cost, and for a model that isn't free checks the monthly, daily and per-job budgets;</li>
 * <li>reserves the estimate, so two workers can't both spend the last of a budget;</li>
 * <li>sends the call and records what it really used.</li>
 * </ol>
 * Calls the budget stops are recorded as BLOCKED, so the admin can see why work is waiting.
 */
@Service
public class AiGateway {

    private static final Logger log = LoggerFactory.getLogger(AiGateway.class);
    private static final BigDecimal MILLION = BigDecimal.valueOf(1_000_000);

    private final AiStore store;
    private final UsageStore usage;
    private final AiProviders providers;
    private final TransactionTemplate tx;
    private final Clock clock;

    private final EmbeddingCache cache;

    public AiGateway(AiStore store, UsageStore usage, AiProviders providers, TransactionTemplate tx,
            Optional<Clock> clock, EmbeddingCache cache) {
        this.cache = cache;
        this.store = store;
        this.usage = usage;
        this.providers = providers;
        this.tx = tx;
        this.clock = clock.orElse(Clock.systemUTC());
    }

    /** The model that makes embeddings now, if one is chosen, enabled and its provider configured. */
    public Optional<AiModel> embeddingModel() {
        AiModel m = store.task(AiTask.EMBEDDING).model();
        return m != null && m.enabled() && providers.get(m.provider()).configured() ? Optional.of(m) : Optional.empty();
    }

    /**
     * One vector per text, from the embedding model. Texts embedded before with the same model come from the cache
     * (Phase 13): no call, no cost; a CACHED usage row records what it saved. Only the rest are sent.
     */
    public List<float[]> embed(List<String> texts, UUID jobId) throws AiUnavailable, AiCallException {
        AiModel m = modelFor(AiTask.EMBEDDING, null);
        List<String> keys = texts.stream().map(EmbeddingCache::key).toList();
        java.util.Map<String, float[]> known = cache.find(m.id(), new java.util.LinkedHashSet<>(keys));
        java.util.LinkedHashMap<String, String> missing = new java.util.LinkedHashMap<>();
        int cachedTokens = 0;
        for (int i = 0; i < texts.size(); i++) {
            if (known.containsKey(keys.get(i))) {
                cachedTokens += estimateTokens(texts.get(i));
            } else {
                missing.putIfAbsent(keys.get(i), texts.get(i));
            }
        }
        if (cachedTokens > 0) {
            usage.insertCached(jobId, AiTask.EMBEDDING, m, cachedTokens, cost(m, cachedTokens, 0));
        }
        if (!missing.isEmpty()) {
            List<String> keysSent = List.copyOf(missing.keySet());
            List<float[]> fresh = embedUncached(m, List.copyOf(missing.values()), jobId);
            for (int i = 0; i < keysSent.size(); i++) {
                cache.put(m.id(), keysSent.get(i), fresh.get(i));
                known.put(keysSent.get(i), fresh.get(i));
            }
        }
        return keys.stream().map(known::get).toList();
    }

    private List<float[]> embedUncached(AiModel m, List<String> texts, UUID jobId) throws AiUnavailable, AiCallException {
        int tokensIn = texts.stream().mapToInt(AiGateway::estimateTokens).sum();
        Call call = reserve(AiTask.EMBEDDING, m, tokensIn, 0, jobId);
        long start = System.nanoTime();
        try {
            AiProvider.Embeddings e = providers.get(m.provider()).embed(m.model(), texts, AiProperties.EMBEDDING_DIMENSIONS);
            int in = e.tokensIn() == null ? tokensIn : e.tokensIn();
            usage.finish(call.id(), UsageStore.Status.SUCCEEDED, in, 0, e.tokensIn() == null, cost(m, in, 0),
                    millis(start), null);
            return e.vectors();
        } catch (AiCallException ex) {
            usage.finish(call.id(), UsageStore.Status.FAILED, 0, 0, true, BigDecimal.ZERO, millis(start), ex.getMessage());
            throw ex;
        } catch (RuntimeException ex) {
            usage.finish(call.id(), UsageStore.Status.UNKNOWN, tokensIn, 0, true, call.estimate(), millis(start),
                    "Unexpected error: " + ex.getClass().getSimpleName());
            throw ex;
        }
    }

    /** One text completion for a task other than embedding, with the site-wide model. */
    public AiProvider.Completion complete(AiTask task, AiProvider.CompletionRequest request, UUID jobId)
            throws AiUnavailable, AiCallException {
        return complete(task, null, request, jobId);
    }

    /**
     * One text completion for a task other than embedding. Writing and checking use the exam category's model when
     * it chose one ({@code categoryId} may be null).
     */
    public AiProvider.Completion complete(AiTask task, UUID categoryId, AiProvider.CompletionRequest request, UUID jobId)
            throws AiUnavailable, AiCallException {
        if (task == AiTask.EMBEDDING) {
            throw new IllegalArgumentException("Use embed() for embeddings");
        }
        AiModel m = modelFor(task, categoryId);
        if (task == AiTask.VALIDATION) {
            checkIndependent(m, categoryId);
        }
        int tokensIn = estimateTokens(request.system()) + estimateTokens(request.user());
        Call call = reserve(task, m, tokensIn, request.maxOutputTokens(), jobId);
        long start = System.nanoTime();
        try {
            AiProvider.Completion c = providers.get(m.provider()).complete(m.model(), request);
            boolean estimated = c.tokensIn() == null || c.tokensOut() == null;
            int in = c.tokensIn() == null ? tokensIn : c.tokensIn();
            int out = c.tokensOut() == null ? estimateTokens(c.text()) : c.tokensOut();
            usage.finish(call.id(), UsageStore.Status.SUCCEEDED, in, out, estimated, cost(m, in, out), millis(start), null);
            return c;
        } catch (AiCallException ex) {
            usage.finish(call.id(), UsageStore.Status.FAILED, 0, 0, true, BigDecimal.ZERO, millis(start), ex.getMessage());
            throw ex;
        } catch (RuntimeException ex) {
            usage.finish(call.id(), UsageStore.Status.UNKNOWN, tokensIn, request.maxOutputTokens(), true, call.estimate(),
                    millis(start), "Unexpected error: " + ex.getClass().getSimpleName());
            throw ex;
        }
    }

    private AiModel modelFor(AiTask task, UUID categoryId) throws AiUnavailable {
        AiModel m = store.choice(task, categoryId).model();
        String what = task.name().toLowerCase();
        if (m == null) {
            throw new AiUnavailable(AiUnavailable.Reason.NOT_CONFIGURED,
                    "No model is chosen for " + what + ". Choose one in Admin → AI settings.");
        }
        if (!m.enabled()) {
            throw new AiUnavailable(AiUnavailable.Reason.NOT_CONFIGURED,
                    "The model chosen for " + what + " (" + m.displayName() + ") is turned off.");
        }
        if (!providers.get(m.provider()).configured()) {
            throw new AiUnavailable(AiUnavailable.Reason.NOT_CONFIGURED,
                    "The " + providers.get(m.provider()).displayName() + " API key isn't set. Add it in AI settings → Providers.");
        }
        if (!m.free() && (m.inputPricePerMtok() == null || (task != AiTask.EMBEDDING && m.outputPricePerMtok() == null))) {
            throw new AiUnavailable(AiUnavailable.Reason.NOT_CONFIGURED,
                    "Enter the price of " + m.displayName() + " (or mark it free) before it can be used.");
        }
        return m;
    }

    private void checkIndependent(AiModel validator, UUID categoryId) throws AiUnavailable {
        AiStore.Choice v = store.choice(AiTask.VALIDATION, categoryId);
        AiModel generator = store.choice(AiTask.GENERATION, categoryId).model();
        if (generator != null && generator.id().equals(validator.id())) {
            throw new AiUnavailable(AiUnavailable.Reason.NOT_CONFIGURED,
                    "Validation must not use the model that writes the questions.");
        }
        if (generator != null && !v.allowSameProvider() && generator.provider() == validator.provider()) {
            throw new AiUnavailable(AiUnavailable.Reason.NOT_CONFIGURED,
                    "Validation must use a different provider from generation. Change one, or allow the same provider.");
        }
    }

    private record Call(UUID id, BigDecimal estimate) {
    }

    private record Decision(Call call, String blocked) {
    }

    /** Checks the budgets and reserves the estimate in one locked step; a blocked call is recorded and refused. */
    private Call reserve(AiTask task, AiModel m, int tokensIn, int tokensOut, UUID jobId) throws AiUnavailable {
        BigDecimal estimate = cost(m, tokensIn, tokensOut);
        Decision d = tx.execute(s -> {
            usage.lockBudget();
            String blocked = m.free() ? null : overBudget(estimate, jobId);
            if (blocked != null) {
                usage.insert(jobId, task, m, UsageStore.Status.BLOCKED, tokensIn, tokensOut, BigDecimal.ZERO, blocked);
                return new Decision(null, blocked);
            }
            return new Decision(new Call(usage.insert(jobId, task, m, UsageStore.Status.RESERVED, tokensIn, tokensOut,
                    estimate, null), estimate), null);
        });
        if (d.blocked() != null) {
            log.info("AI call blocked by budget: task={} model={} estimate={}", task, m.model(), estimate);
            throw new AiUnavailable(AiUnavailable.Reason.BUDGET, d.blocked());
        }
        return d.call();
    }

    private String overBudget(BigDecimal estimate, UUID jobId) {
        var now = clock.instant();
        BigDecimal month = store.limit(AiStore.Scope.MONTH);
        if (usage.spentSince(UsageStore.monthStart(now)).add(estimate).compareTo(month) > 0) {
            return month.signum() == 0
                    ? "Paid AI calls are blocked: the monthly budget is $0. Set a budget in Admin → AI settings, or use a free model."
                    : "This month's AI budget ($" + month.toPlainString() + ") would be passed. Raise it or wait for next month.";
        }
        BigDecimal day = store.limit(AiStore.Scope.DAY);
        if (usage.spentSince(UsageStore.dayStart(now)).add(estimate).compareTo(day) > 0) {
            return "Today's AI budget ($" + day.toPlainString() + ") would be passed. Raise it or wait until tomorrow (UTC).";
        }
        if (jobId != null) {
            BigDecimal job = store.limit(AiStore.Scope.JOB);
            if (usage.spentByJob(jobId).add(estimate).compareTo(job) > 0) {
                return "This job would pass the per-job AI budget ($" + job.toPlainString() + ").";
            }
        }
        return null;
    }

    public static BigDecimal cost(AiModel m, int tokensIn, int tokensOut) {
        if (m.free()) {
            return BigDecimal.ZERO;
        }
        BigDecimal in = m.inputPricePerMtok() == null ? BigDecimal.ZERO : m.inputPricePerMtok();
        BigDecimal out = m.outputPricePerMtok() == null ? BigDecimal.ZERO : m.outputPricePerMtok();
        return in.multiply(BigDecimal.valueOf(tokensIn)).add(out.multiply(BigDecimal.valueOf(tokensOut)))
                .divide(MILLION, 6, RoundingMode.UP);
    }

    /** About four characters per token, rounded up; good enough to check a budget before a call. */
    public static int estimateTokens(String text) {
        return text == null || text.isEmpty() ? 0 : (text.length() + 3) / 4;
    }

    private static long millis(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }
}
