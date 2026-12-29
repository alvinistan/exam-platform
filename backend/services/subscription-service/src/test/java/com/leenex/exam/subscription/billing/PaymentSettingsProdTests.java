package com.leenex.exam.subscription.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.ActiveProfiles;

/** On the live site an administrator can't save the sandbox, where test cards would open real plans. */
@ActiveProfiles("prod")
class PaymentSettingsProdTests extends PaymentTestSupport {

    @Test
    void theSandboxIsRefusedAndIgnoredHoweverItGotThere() throws Exception {
        jdbc.update("DELETE FROM payment_setting");
        MockHttpServletResponse r = expect(call(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                .put(PaymentSettingsTests.URL), ADMIN, PaymentSettingsTests.input(0, Map.of("sandbox", true))), 400);
        assertThat((String) read(r, "$.errors[0].field")).isEqualTo("sandbox");
        expect(call(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put(PaymentSettingsTests.URL), ADMIN,
                PaymentSettingsTests.input(0, Map.of())), 200);
        jdbc.update("UPDATE payment_setting SET sandbox = true");
        assertThat((String) read(expect(call(get("/api/plans"), null, null), 200), "$.provider")).isEqualTo("NONE");
        jdbc.update("DELETE FROM payment_setting");
    }
}
