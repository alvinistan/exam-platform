package com.leenex.exam.knowledge.monitor;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;

import com.leenex.exam.knowledge.KnowledgeTestSupport;
import com.leenex.exam.platform.security.TestTokens;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The AI overview (Phase 13): spending against budgets, warnings, jobs and waiting work. */
class OverviewTests extends KnowledgeTestSupport {

    private final String admin = "Bearer " + TestTokens.admin(UUID.randomUUID());

    @BeforeEach
    void setUp() {
        resetAi();
        cleanLibrary();
    }

    private void call(String task, String status, String cost, String hoursAgo) {
        jdbc.update("""
                INSERT INTO ai_usage (id, created_at, finished_at, task, provider, model, status, tokens_in, tokens_out, cost_usd,
                                      latency_ms)
                VALUES (gen_random_uuid(), now() - CAST(? AS interval), now(), ?, 'GEMINI', 'gemini-test', ?, 1000, 200,
                        CAST(? AS numeric), 800)""", hoursAgo + " hours", task, status, cost);
    }

    @Test
    void spendingAgainstTheBudgetsWithWarnings() throws Exception {
        jdbc.update("UPDATE ai_budget SET limit_usd = 10 WHERE scope = 'MONTH'");
        jdbc.update("UPDATE ai_budget SET limit_usd = 2 WHERE scope = 'DAY'");
        call("GENERATION", "SUCCEEDED", "1.70", "0");
        call("VALIDATION", "SUCCEEDED", "0.40", "0");
        call("VALIDATION", "FAILED", "0", "0");
        call("GENERATION", "BLOCKED", "0", "0");
        mvc.perform(get("/api/admin/ai/overview").param("days", "7").header("Authorization", admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.month.limitUsd").value(10))
                .andExpect(jsonPath("$.today.percent").value(105))
                .andExpect(jsonPath("$.days.length()").value(7))
                .andExpect(jsonPath("$.days[6].calls").value(3))
                .andExpect(jsonPath("$.days[6].blocked").value(1))
                .andExpect(jsonPath("$.byTask[0].key").value("GENERATION"))
                .andExpect(jsonPath("$.byTask[0].avgLatencyMs").value(800))
                .andExpect(jsonPath("$.byModel[0].label").value("GEMINI · gemini-test"))
                .andExpect(jsonPath("$.warnings[*].message", hasItem(containsString("Today's AI budget is used up"))))
                .andExpect(jsonPath("$.warnings[*].message", hasItem("1 AI call was blocked by the budgets today.")))
                .andExpect(jsonPath("$.warnings[*].message", hasItem(containsString("1 AI call failed today"))));
    }

    @Test
    void jobHealthAndWaitingWork() throws Exception {
        jdbc.update("""
                INSERT INTO job (id, type, idempotency_key, status, attempts, last_error, started_at, finished_at)
                VALUES (gen_random_uuid(), 'GENERATION', 'k1', 'FAILED', 3, 'The provider answered 500', now() - interval '2 minutes', now())""");
        jdbc.update("""
                INSERT INTO job (id, type, idempotency_key, status, locked_by, locked_until, started_at)
                VALUES (gen_random_uuid(), 'INDEXING', 'k2', 'RUNNING', 'worker-1', now() - interval '5 minutes', now() - interval '20 minutes')""");
        jdbc.update("INSERT INTO job (id, type, idempotency_key, run_after) VALUES (gen_random_uuid(), 'INDEXING', 'k3', now() - interval '90 seconds')");
        mvc.perform(get("/api/admin/ai/overview").header("Authorization", admin))
                .andExpect(jsonPath("$.jobs[?(@.type == 'INDEXING')].stuck").value(1))
                .andExpect(jsonPath("$.jobs[?(@.type == 'INDEXING')].queued").value(1))
                .andExpect(jsonPath("$.recentFailures[0].error").value("The provider answered 500"))
                .andExpect(jsonPath("$.warnings[*].level", hasItem("DANGER")))
                .andExpect(jsonPath("$.waiting.materialsToApprove").value(0));
        mvc.perform(get("/api/admin/ai/overview").header("Authorization", "Bearer " + TestTokens.student(UUID.randomUUID())))
                .andExpect(status().isForbidden());
    }
}
