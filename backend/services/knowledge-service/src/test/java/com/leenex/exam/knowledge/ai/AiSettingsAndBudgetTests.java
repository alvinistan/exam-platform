package com.leenex.exam.knowledge.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.leenex.exam.knowledge.FakeAi;
import com.leenex.exam.knowledge.KnowledgeTestSupport;
import com.leenex.exam.platform.security.TestTokens;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;

/** AI settings, and the budget rules every AI call goes through (ADR-019). */
class AiSettingsAndBudgetTests extends KnowledgeTestSupport {

    private final String admin = "Bearer " + TestTokens.admin(UUID.randomUUID());

    @Autowired
    AiGateway gateway;

    @Autowired
    UsageStore usage;

    @BeforeEach
    void clean() {
        resetAi();
    }

    private ResultActions addModel(String json) throws Exception {
        return mvc.perform(post("/api/admin/ai/models").header("Authorization", admin)
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private String model(String provider, String model, boolean embedding, boolean free, String inPrice, String outPrice)
            throws Exception {
        String body = addModel("""
                {"provider": "%s", "model": "%s", "displayName": "%s", "forEmbedding": %s, "forText": %s, "free": %s,
                 "inputPricePerMtok": %s, "outputPricePerMtok": %s, "enabled": true}"""
                .formatted(provider, model, model, embedding, !embedding, free, inPrice, outPrice))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.id");
    }

    private ResultActions choose(String task, String modelId, boolean sameProvider) throws Exception {
        int version = jdbc.queryForObject("SELECT version FROM ai_task_setting WHERE task = ?", Integer.class, task);
        return mvc.perform(put("/api/admin/ai/settings/tasks/{t}", task).header("Authorization", admin)
                .header("If-Match", "\"" + version + "\"").contentType(MediaType.APPLICATION_JSON)
                .content("{\"modelId\": " + (modelId == null ? "null" : "\"" + modelId + "\"")
                        + ", \"allowSameProvider\": " + sameProvider + "}"));
    }

    private void budget(String scope, String limit) throws Exception {
        int version = jdbc.queryForObject("SELECT version FROM ai_budget WHERE scope = ?", Integer.class, scope);
        mvc.perform(put("/api/admin/ai/budgets/{s}", scope).header("Authorization", admin)
                        .header("If-Match", String.valueOf(version)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"limitUsd\": " + limit + "}"))
                .andExpect(status().isOk());
    }

    private List<String> statuses() {
        return jdbc.queryForList("SELECT status FROM ai_usage ORDER BY created_at", String.class);
    }

    @Test
    void providersShowWhetherTheyAreConfiguredButNeverTheKey() throws Exception {
        String body = mvc.perform(get("/api/admin/ai/providers").header("Authorization", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(3)))
                .andExpect(jsonPath("$[?(@.provider == 'OPENAI')].configured").value(true))
                .andExpect(jsonPath("$[?(@.provider == 'COMPATIBLE')].configured").value(false))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain(FakeAi.OPENAI_KEY).doesNotContain(FakeAi.GEMINI_KEY);
        mvc.perform(get("/api/admin/ai/providers/OPENAI/models").header("Authorization", admin))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0]").value("gpt-test"));
        mvc.perform(get("/api/admin/ai/providers/COMPATIBLE/models").header("Authorization", admin))
                .andExpect(status().isConflict());
        FakeAi.answer("/openai/models", r -> new FakeAi.Reply(401, "{}"));
        mvc.perform(get("/api/admin/ai/providers/OPENAI/models").header("Authorization", admin))
                .andExpect(status().isBadGateway()).andExpect(jsonPath("$.code").value("AI_PROVIDER_ERROR"));
    }

    @Test
    void aPaidModelNeedsItsPricesAndAModelIsAddedOnce() throws Exception {
        addModel("""
                {"provider": "OPENAI", "model": "gpt-test", "displayName": "GPT", "forText": true, "free": false,
                 "inputPricePerMtok": 0.4, "enabled": true}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].field").value("outputPricePerMtok"));
        addModel("""
                {"provider": "OPENAI", "model": "bad model!", "displayName": "X", "forText": true, "free": true, "enabled": true}""")
                .andExpect(status().isBadRequest());
        model("OPENAI", "gpt-test", false, false, "0.4", "1.6");
        addModel("""
                {"provider": "OPENAI", "model": "gpt-test", "displayName": "Again", "forText": true, "free": true, "enabled": true}""")
                .andExpect(status().isConflict());
    }

    @Test
    void eachTaskTakesOnlyAFittingModelAndValidationUsesAnotherProvider() throws Exception {
        String embed = model("OPENAI", "text-embedding-3-small", true, false, "0.02", "null");
        String gpt = model("OPENAI", "gpt-test", false, false, "0.4", "1.6");
        String geminiText = model("GEMINI", "gemini-test", false, true, "null", "null");

        choose("EMBEDDING", gpt, false).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].message").value("This model isn't marked as an embedding model."));
        choose("EMBEDDING", embed, false).andExpect(status().isOk());
        choose("GENERATION", gpt, false).andExpect(status().isOk());
        choose("VALIDATION", gpt, false).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].message", containsString("different provider")));
        choose("VALIDATION", geminiText, false).andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.task == 'VALIDATION')].model.displayName").value("gemini-test"));
        choose("GENERATION", embed, true).andExpect(status().isBadRequest());

        // the same provider only when an admin says so
        choose("VALIDATION", gpt, true).andExpect(status().isOk());
        // stale If-Match
        mvc.perform(put("/api/admin/ai/settings/tasks/EMBEDDING").header("Authorization", admin).header("If-Match", "0")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"modelId\": null}"))
                .andExpect(status().isConflict());
    }

    @Test
    void withTheDefaultZeroBudgetAPaidCallIsBlockedRecordedAndNeverSent() throws Exception {
        choose("EMBEDDING", model("OPENAI", "text-embedding-3-small", true, false, "0.02", "null"), false);
        assertThatThrownBy(() -> gateway.embed(List.of("cells"), null))
                .isInstanceOfSatisfying(AiUnavailable.class, e -> {
                    assertThat(e.reason()).isEqualTo(AiUnavailable.Reason.BUDGET);
                    assertThat(e.getMessage()).contains("monthly budget is $0");
                });
        assertThat(FakeAi.requests()).isEmpty();
        assertThat(statuses()).containsExactly("BLOCKED");
        mvc.perform(get("/api/admin/ai/usage").header("Authorization", admin))
                .andExpect(jsonPath("$.summary.monthBlocked").value(1))
                .andExpect(jsonPath("$.items[0].status").value("BLOCKED"));
    }

    @Test
    void aFreeModelNeedsNoBudgetAndCostsNothing() throws Exception {
        choose("EMBEDDING", model("GEMINI", "gemini-embedding-test", true, true, "null", "null"), false);
        assertThat(gateway.embed(List.of("cells", "tissues"), null)).hasSize(2);
        assertThat(statuses()).containsExactly("SUCCEEDED");
        assertThat(jdbc.queryForObject("SELECT cost_usd FROM ai_usage", BigDecimal.class)).isEqualByComparingTo("0");
        assertThat(jdbc.queryForObject("SELECT tokens_estimated FROM ai_usage", Boolean.class)).isTrue();
    }

    @Test
    void withinBudgetTheRealTokensAreChargedAndTheDailyAndJobLimitsAlsoApply() throws Exception {
        String gpt = model("OPENAI", "gpt-test", false, false, "1.0", "10.0");
        choose("GENERATION", gpt, false);
        budget("MONTH", "5");
        budget("DAY", "1");
        budget("JOB", "1");
        AiProvider.CompletionRequest ask = new AiProvider.CompletionRequest("Rules.", "Question?", 1000, true, null);
        gateway.complete(AiTask.GENERATION, ask, null);
        // the fake reports 1000 in and 200 out: 1000 × $1/M + 200 × $10/M = $0.003
        assertThat(jdbc.queryForObject("SELECT cost_usd FROM ai_usage", BigDecimal.class)).isEqualByComparingTo("0.003");
        assertThat(jdbc.queryForObject("SELECT tokens_in || '/' || tokens_out FROM ai_usage", String.class)).isEqualTo("1000/200");

        budget("DAY", "0.003");
        assertThatThrownBy(() -> gateway.complete(AiTask.GENERATION, ask, null))
                .isInstanceOfSatisfying(AiUnavailable.class, e -> assertThat(e.getMessage()).contains("Today's AI budget"));

        budget("DAY", "1");
        budget("JOB", "0.001");
        UUID job = UUID.randomUUID();
        jdbc.update("INSERT INTO job (id, type, idempotency_key) VALUES (?, 'TEST_OK', ?)", job, job.toString());
        assertThatThrownBy(() -> gateway.complete(AiTask.GENERATION, ask, job))
                .isInstanceOfSatisfying(AiUnavailable.class, e -> assertThat(e.getMessage()).contains("per-job"));
        assertThat(statuses()).containsExactly("SUCCEEDED", "BLOCKED", "BLOCKED");
        mvc.perform(get("/api/admin/ai/budgets").header("Authorization", admin))
                .andExpect(jsonPath("$[?(@.scope == 'MONTH')].spentUsd").value(0.003));
    }

    @Test
    void aFailedCallCostsNothingAndACallLeftOutIsCountedAsMaybeCharged() throws Exception {
        choose("EMBEDDING", model("OPENAI", "text-embedding-3-small", true, false, "0.02", "null"), false);
        budget("MONTH", "1");
        budget("DAY", "1");
        FakeAi.answer("/openai/embeddings", r -> new FakeAi.Reply(500, "{}"));
        assertThatThrownBy(() -> gateway.embed(List.of("cells"), null)).isInstanceOf(AiCallException.class);
        assertThat(statuses()).containsExactly("FAILED");

        jdbc.update("""
                INSERT INTO ai_usage (id, created_at, task, provider, model, status, cost_usd)
                VALUES (?, now() - interval '2 hours', 'EMBEDDING', 'OPENAI', 'x', 'RESERVED', 0.5)""", UUID.randomUUID());
        assertThat(usage.markAbandoned(Instant.now().minusSeconds(600))).isEqualTo(1);
        assertThat(usage.summary(Instant.now()).monthUsd()).isEqualByComparingTo("0.5");
    }

    @Test
    void nothingIsCalledWhenNoModelIsChosen() {
        assertThatThrownBy(() -> gateway.embed(List.of("x"), null))
                .isInstanceOfSatisfying(AiUnavailable.class, e -> {
                    assertThat(e.reason()).isEqualTo(AiUnavailable.Reason.NOT_CONFIGURED);
                    assertThat(e.getMessage()).contains("No model is chosen for embedding");
                });
        assertThat(gateway.embeddingModel()).isEmpty();
        assertThat(statuses()).isEmpty();
    }
}
