package com.leenex.exam.subscription.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.leenex.exam.platform.security.TestTokens;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.ActiveProfiles;

/** A prod server left on the TEST provider: it starts and shows plans, but nothing can be bought or "test paid". */
@ActiveProfiles("prod")
class PaymentsOffTests extends PaymentTestSupport {

    @Test
    void plansAreShownButNobodyGetsOneWithoutPaying() throws Exception {
        UUID studentId = UUID.randomUUID();
        String student = TestTokens.student(studentId);
        String planId = plan("one-month", 1, 150000, "LKR", true);

        MockHttpServletResponse plans = expect(call(get("/api/plans"), null, null), 200);
        assertThat((String) read(plans, "$.provider")).isEqualTo("NONE");
        assertThat((Boolean) read(plans, "$.testPayments")).isFalse();

        MockHttpServletResponse refused = expect(checkout(student, planId, "off-0000001"), 503);
        assertThat((String) read(refused, "$.code")).isEqualTo("SERVICE_UNAVAILABLE");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM payment_transaction", Integer.class)).isZero();

        // The stand-in's confirm endpoint is closed too.
        expect(call(post("/api/payments/test/" + UUID.randomUUID()), student, Map.of("outcome", "SUCCEEDED")), 404);
        assertThat(premium(student)).isFalse();
    }
}
