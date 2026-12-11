package com.leenex.exam.knowledge.ai;

import com.leenex.exam.platform.security.CurrentUser;
import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * AI settings (contract tag Admin AI settings): which providers are configured (never their keys), the model registry,
 * the model for each task, budgets and usage. Admin only, like everything under /api/admin.
 */
@RestController
@RequestMapping("/api/admin/ai")
public class AdminAiController {

    public record ModelInput(
            @NotNull Provider provider,
            @NotBlank @Size(max = 128) String model,
            @NotBlank @Size(max = 120) String displayName,
            Boolean forEmbedding,
            Boolean forText,
            Boolean free,
            @DecimalMin("0") @DecimalMax("100000") BigDecimal inputPricePerMtok,
            @DecimalMin("0") @DecimalMax("100000") BigDecimal outputPricePerMtok,
            Boolean enabled,
            @Size(max = 1000) String notes) {
    }

    public record TaskInput(UUID modelId, Boolean allowSameProvider) {
    }

    /**
     * @param apiKey  the key; never returned
     * @param baseUrl the API address (OpenAI-compatible services only)
     * @param name    the name shown to admins (OpenAI-compatible services only)
     * @param test    check the key with the provider first (default true); a key the provider refuses isn't saved
     */
    public record KeyInput(@NotBlank @Size(max = 1000) String apiKey, @Size(max = 500) String baseUrl,
                           @Size(max = 80) String name, Boolean test) {
    }

    public record BudgetInput(@NotNull @DecimalMin("0") @DecimalMax("100000") BigDecimal limitUsd) {
    }

    public record BudgetView(AiStore.Scope scope, BigDecimal limitUsd, BigDecimal spentUsd, int version, Instant updatedAt) {
    }

    public record UsagePage(UsageStore.Summary summary, List<UsageStore.Usage> items, int page, int size, long totalElements) {
    }

    private final AiStore store;
    private final UsageStore usage;
    private final AiProviders providers;
    private final AiSettingsService settings;
    private final ProviderKeys keys;

    public AdminAiController(AiStore store, UsageStore usage, AiProviders providers, AiSettingsService settings,
                             ProviderKeys keys) {
        this.store = store;
        this.usage = usage;
        this.providers = providers;
        this.settings = settings;
        this.keys = keys;
    }

    /**
     * Saves a provider's API key, encrypted, used instead of the server's .env key from the next call. Unless test is
     * false, the provider is asked for its model list with the key first, and a key it refuses isn't saved.
     */
    @PutMapping("/providers/{provider}/key")
    public AiProviders.Status saveKey(@PathVariable Provider provider, @Valid @RequestBody KeyInput in) {
        String baseUrl = provider == Provider.COMPATIBLE ? in.baseUrl() : null;
        if (provider == Provider.COMPATIBLE && (baseUrl == null || baseUrl.isBlank())
                && !providers.connection(provider).baseUrl().startsWith("http")) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "Enter the service's API address.");
        }
        AiProvider trial = providers.trial(provider, in.apiKey(), baseUrl);
        try {
            new AiProperties.Connection("x", baseUrl == null || baseUrl.isBlank()
                    ? providers.connection(provider).baseUrl() : baseUrl, "x",
                    providers.connection(provider).httpHosts()).base();
        } catch (RuntimeException e) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "The API address must start with https://.");
        }
        if (!Boolean.FALSE.equals(in.test())) {
            try {
                trial.listModels();
            } catch (AiCallException e) {
                throw new ApiException(ProblemCode.VALIDATION_FAILED, "The key wasn't saved: " + e.getMessage());
            }
        }
        keys.save(provider, in.apiKey(), baseUrl, provider == Provider.COMPATIBLE ? in.name() : null,
                com.leenex.exam.platform.security.CurrentUser.id());
        return status(provider);
    }

    /** Removes the saved key; the server's .env key, if any, is used again. */
    @org.springframework.web.bind.annotation.DeleteMapping("/providers/{provider}/key")
    public AiProviders.Status removeKey(@PathVariable Provider provider) {
        keys.remove(provider, com.leenex.exam.platform.security.CurrentUser.id());
        return status(provider);
    }

    private AiProviders.Status status(Provider provider) {
        return providers.statuses().stream().filter(s -> s.provider() == provider).findFirst().orElseThrow();
    }

    @GetMapping("/providers")
    public List<AiProviders.Status> providers() {
        return providers.statuses();
    }

    /** The provider's own list of model IDs (needs the key). 502 AI_PROVIDER_ERROR with the provider's reason. */
    @GetMapping("/providers/{provider}/models")
    public List<String> providerModels(@PathVariable Provider provider) {
        AiProvider p = providers.get(provider);
        if (!p.configured()) {
            throw new ApiException(ProblemCode.CONFLICT, "No " + p.displayName() + " API key is set. Add it under Providers.");
        }
        try {
            return p.listModels();
        } catch (AiCallException e) {
            throw new ApiException(ProblemCode.AI_PROVIDER_ERROR, e.getMessage());
        }
    }

    @GetMapping("/models")
    public List<AiModel> models() {
        return store.models();
    }

    @PostMapping("/models")
    @ResponseStatus(HttpStatus.CREATED)
    public AiModel addModel(@Valid @RequestBody ModelInput in) {
        return settings.addModel(toStore(in));
    }

    @PutMapping("/models/{id}")
    public AiModel updateModel(@PathVariable UUID id, @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @Valid @RequestBody ModelInput in) {
        return settings.updateModel(id, ifMatchVersion(ifMatch), toStore(in));
    }

    @GetMapping("/settings/tasks")
    public List<AiStore.TaskSetting> tasks() {
        return store.tasks();
    }

    @PutMapping("/settings/tasks/{task}")
    public List<AiStore.TaskSetting> updateTask(@PathVariable AiTask task,
            @RequestHeader(value = "If-Match", required = false) String ifMatch, @Valid @RequestBody TaskInput in) {
        settings.updateTask(CurrentUser.id(), task, ifMatchVersion(ifMatch), in.modelId(), Boolean.TRUE.equals(in.allowSameProvider()));
        return store.tasks();
    }

    @GetMapping("/budgets")
    public List<BudgetView> budgets() {
        UsageStore.Summary s = usage.summary(Instant.now());
        return store.budgets().stream().map(b -> new BudgetView(b.scope(), b.limitUsd(), switch (b.scope()) {
            case MONTH -> s.monthUsd();
            case DAY -> s.todayUsd();
            case JOB -> null;
        }, b.version(), b.updatedAt())).toList();
    }

    @PutMapping("/budgets/{scope}")
    public List<BudgetView> updateBudget(@PathVariable AiStore.Scope scope,
            @RequestHeader(value = "If-Match", required = false) String ifMatch, @Valid @RequestBody BudgetInput in) {
        settings.updateBudget(CurrentUser.id(), scope, ifMatchVersion(ifMatch), in.limitUsd());
        return budgets();
    }

    @GetMapping("/usage")
    public UsagePage usage(@RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "50") @Min(1) @Max(200) int size) {
        return new UsagePage(usage.summary(Instant.now()), usage.recent(page, size), page, size, usage.count());
    }

    private static AiStore.ModelInput toStore(ModelInput in) {
        return new AiStore.ModelInput(in.provider(), in.model().strip(), in.displayName().strip(),
                Boolean.TRUE.equals(in.forEmbedding()), Boolean.TRUE.equals(in.forText()), Boolean.TRUE.equals(in.free()),
                in.inputPricePerMtok(), in.outputPricePerMtok(), !Boolean.FALSE.equals(in.enabled()),
                in.notes() == null || in.notes().isBlank() ? null : in.notes().strip());
    }

    static int ifMatchVersion(String ifMatch) {
        if (ifMatch == null || ifMatch.isBlank()) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "If-Match header with the record version is required.");
        }
        String v = ifMatch.trim();
        if (v.startsWith("W/")) {
            v = v.substring(2);
        }
        try {
            return Integer.parseInt(v.replace("\"", ""));
        } catch (NumberFormatException e) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "If-Match must be the record version.");
        }
    }

    static ApiException invalid(String field, String message) {
        return new ApiException(ProblemCode.VALIDATION_FAILED, "One or more fields are invalid.",
                Map.of("errors", List.of(Map.of("field", field, "message", message))));
    }
}
