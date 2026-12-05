package com.leenex.exam.subscription.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.leenex.exam.platform.security.PlatformJwt;
import com.leenex.exam.platform.security.TestTokens;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;

/**
 * Learning Phase 5 (DESIGN §4): a plan may also unlock the Learn area's paid chapters, for every category or chosen
 * ones. What was bought is copied onto the entitlement, so later plan changes don't alter it. Existing plans unlock
 * nothing (D8).
 */
class LearningAccessTests extends PaymentTestSupport {

    static final String CONTENT = TestTokens.builder().subject("content-service").roles(PlatformJwt.ROLE_SERVICE)
            .scope("billing.learning-access").build();

    final UUID cambridge = UUID.randomUUID();
    final UUID school = UUID.randomUUID();
    final UUID studentId = UUID.randomUUID();
    final String student = TestTokens.student(studentId);

    @Test
    void aPlanWithoutLearningUnlocksNoChapters() throws Exception {
        String planId = plan("all-1m", 1, 300000L, "LKR", true);
        assertThat((String) read(expect(call(get("/api/admin/billing/plans"), ADMIN, null), 200),
                "$[0].learning.scope")).isEqualTo("NONE");
        assertThat(decide(studentId, cambridge)).containsEntry("allowed", false).containsEntry("reason", "NO_PLAN");
        buy(planId, "plan-none");
        assertThat(decide(studentId, cambridge)).containsEntry("allowed", false)
                .containsEntry("reason", "PLAN_EXCLUDES_LEARNING");
    }

    @Test
    void aCategoryPlanUnlocksOnlyItsCategoriesAndKeepsWhatWasBought() throws Exception {
        Map<String, Object> body = learningPlan("cambridge-3m", "CATEGORIES", List.of(cambridge));
        String planId = plan(body);
        MockHttpServletResponse onSale = expect(call(get("/api/plans"), null, null), 200);
        assertThat((String) read(onSale, "$.plans[0].learning.scope")).isEqualTo("CATEGORIES");
        assertThat((List<String>) read(onSale, "$.plans[0].learning.categoryIds")).containsExactly(cambridge.toString());

        buy(planId, "plan-cambridge");
        Map<String, Object> allowed = decide(studentId, cambridge);
        assertThat(allowed).containsEntry("allowed", true);
        assertThat(allowed.get("until")).isNotNull();
        assertThat(decide(studentId, school)).containsEntry("reason", "PLAN_EXCLUDES_LEARNING");

        // changing the plan later doesn't change what the student bought
        body.put("learningScope", "NONE");
        body.put("learningCategoryIds", List.of());
        expect(call(put("/api/admin/billing/plans/" + planId).header("If-Match", "\"0\""), ADMIN, body), 200);
        assertThat(decide(studentId, cambridge)).containsEntry("allowed", true);

        // a revoked or expired entitlement stops access straight away
        jdbc.update("UPDATE entitlement SET ends_at = now() - interval '1 second', starts_at = now() - interval '1 day'");
        assertThat(decide(studentId, cambridge)).containsEntry("allowed", false).containsEntry("reason", "NO_PLAN");
    }

    @Test
    void anAllPlanAndAGrantUnlockEveryCategory() throws Exception {
        buy(plan(learningPlan("everything-1m", "ALL", List.of())), "plan-all");
        assertThat(decide(studentId, school)).containsEntry("allowed", true);

        UUID other = UUID.randomUUID();
        Map<String, Object> grant = new HashMap<>(Map.of("studentId", other.toString(),
                "endsAt", OffsetDateTime.now().plusDays(30).toString(), "reason", "Teacher's account"));
        expect(call(post("/api/admin/billing/entitlements"), ADMIN, grant), 201);
        assertThat(decide(other, cambridge)).containsEntry("allowed", true); // a new grant includes Learning

        UUID third = UUID.randomUUID();
        grant.put("studentId", third.toString());
        grant.put("learningScope", "NONE");
        MockHttpServletResponse g = expect(call(post("/api/admin/billing/entitlements"), ADMIN, grant), 201);
        assertThat((String) read(g, "$.learningScope")).isEqualTo("NONE");
        assertThat(decide(third, cambridge)).containsEntry("reason", "PLAN_EXCLUDES_LEARNING");
        grant.put("learningScope", "SOME");
        expect(call(post("/api/admin/billing/entitlements"), ADMIN, grant), 400);
    }

    @Test
    void learningSettingsAreCheckedAndTheDecisionNeedsItsOwnScope() throws Exception {
        expect(call(post("/api/admin/billing/plans"), ADMIN, learningPlan("bad-1", "CATEGORIES", List.of())), 400);
        expect(call(post("/api/admin/billing/plans"), ADMIN, learningPlan("bad-2", "SOME", List.of())), 400);
        // ALL ignores any listed categories
        String planId = plan(learningPlan("all-2", "ALL", List.of(cambridge)));
        assertThat((List<?>) read(expect(call(get("/api/admin/billing/plans"), ADMIN, null), 200),
                "$[?(@.id == '" + planId + "')].learning.categoryIds[*]")).isEmpty();

        Map<String, Object> in = Map.of("studentId", studentId.toString(), "categoryId", cambridge.toString());
        expect(call(post("/internal/learning-access-decisions"), DECIDER, in), 403); // billing.access isn't enough
        expect(call(post("/internal/learning-access-decisions"), student, in), 403);
        expect(call(post("/internal/learning-access-decisions"), null, in), 401);
        expect(call(post("/internal/learning-access-decisions"), CONTENT, Map.of("studentId", studentId.toString())), 400);
    }

    // ---- helpers

    Map<String, Object> learningPlan(String code, String scope, List<UUID> categories) {
        Map<String, Object> body = planBody(code, 3, 900000L, null, "ALL", List.of(), null, null, null, true);
        body.put("learningScope", scope);
        body.put("learningCategoryIds", categories.stream().map(UUID::toString).toList());
        return body;
    }

    void buy(String planId, String key) throws Exception {
        MockHttpServletResponse r = expect(call(post("/api/subscriptions/checkout").header("Idempotency-Key", key),
                student, Map.of("planId", planId, "currency", "LKR", "customer", customer())), 201);
        String tx = read(r, "$.transactionId");
        assertThat((String) read(expect(call(post("/api/payments/test/" + tx), student, Map.of("outcome", "SUCCEEDED")),
                200), "$.result")).isEqualTo("ACTIVATED");
    }

    Map<String, Object> decide(UUID student, UUID category) throws Exception {
        MockHttpServletResponse r = expect(call(post("/internal/learning-access-decisions"), CONTENT,
                Map.of("studentId", student.toString(), "categoryId", category.toString())), 200);
        return json.readValue(r.getContentAsString(), Map.class);
    }
}
