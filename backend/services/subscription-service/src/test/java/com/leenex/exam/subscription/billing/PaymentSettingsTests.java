package com.leenex.exam.subscription.billing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.leenex.exam.platform.security.TestTokens;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;

/** PayHere details saved in Admin (ADR-024), on a server whose own setting is the TEST stand-in. */
class PaymentSettingsTests extends PaymentTestSupport {

    static final String URL = "/api/admin/billing/payment-settings";
    static final String LIVE = "live-merchant-secret-abcd";

    final String student = TestTokens.student(UUID.randomUUID());

    @BeforeEach
    void nothingSaved() {
        jdbc.update("DELETE FROM payment_setting");
    }

    static Map<String, Object> input(long version, Map<String, Object> changes) {
        Map<String, Object> m = new HashMap<>(Map.of("version", version, "enabled", true, "sandbox", false, "merchantId",
                "2222222", "merchantSecret", LIVE, "appId", "", "appSecret", "", "check", false));
        m.putAll(changes);
        return m;
    }

    MockHttpServletResponse save(long version, Map<String, Object> changes, int status) throws Exception {
        return expect(call(put(URL), ADMIN, input(version, changes)), status);
    }

    long version() throws Exception {
        return ((Number) read(expect(call(get(URL), ADMIN, null), 200), "$.version")).longValue();
    }

    String notify(String merchant, String order, String secret) throws Exception {
        return mvc.perform(post("/api/payments/webhooks/payhere").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .param("merchant_id", merchant).param("order_id", order).param("payment_id", "3200" + java.util.concurrent.ThreadLocalRandom.current().nextInt(100_000, 999_999)).param("payhere_amount", "4500.00")
                .param("payhere_currency", "LKR").param("status_code", "2").param("md5sig",
                        PayHereSigner.notificationSignature(merchant, order, "4500.00", "LKR", "2", secret)))
                .andReturn().getResponse().getContentAsString();
    }

    @Test
    void savedDetailsTakePaymentsAtOnceAndAreNeverShown() throws Exception {
        assertThat((String) read(expect(call(get(URL), ADMIN, null), 200), "$.source")).isEqualTo("NONE");
        MockHttpServletResponse saved = save(0, Map.of("appId", "4OVx1", "appSecret", "refund-secret-wxyz"), 200);
        assertThat((String) read(saved, "$.provider")).isEqualTo("PAYHERE");
        assertThat((String) read(saved, "$.merchantSecretHint")).isEqualTo("abcd");
        assertThat((String) read(saved, "$.notifyUrl")).isEqualTo("https://exams.example.lk/api/payments/webhooks/payhere");
        assertThat(saved.getContentAsString()).doesNotContain(LIVE).doesNotContain("refund-secret");
        assertThat(jdbc.queryForList("SELECT summary::text FROM audit_event WHERE action = 'PAYMENT_SETTINGS_SAVED'", String.class))
                .isNotEmpty().allSatisfy(s -> assertThat(s).doesNotContain("secret-"));

        String planId = plan("saved-keys", 1, 450000, "LKR", true);
        MockHttpServletResponse checkout = expect(checkout(student, planId, "saved-00001"), 201);
        String tx = read(checkout, "$.transactionId");
        assertThat((String) read(checkout, "$.action")).isEqualTo("https://www.payhere.lk/pay/checkout");
        assertThat((String) read(checkout, "$.fields.hash"))
                .isEqualTo(PayHereSigner.checkoutHash("2222222", tx, "4500.00", "LKR", LIVE));
        assertThat(notify("2222222", tx, "guess")).isEqualTo("invalid signature");
        assertThat(notify("2222222", tx, LIVE)).isEqualTo("ACTIVATED");
        assertThat(premium(student)).isTrue();
    }

    @Test
    void aPaymentOnItsWayStillCountsAfterTheSecretIsReplaced() throws Exception {
        save(0, Map.of(), 200);
        String planId = plan("rotated", 1, 450000, "LKR", true);
        String tx = read(expect(checkout(student, planId, "rotated-0001"), 201), "$.transactionId");
        save(version(), Map.of("merchantSecret", "a-new-live-secret-efgh"), 200);
        assertThat(notify("2222222", tx, LIVE)).isEqualTo("ACTIVATED");

        jdbc.update("UPDATE payment_setting SET created_at = created_at - interval '3 days'");
        String later = read(expect(checkout(student, planId, "rotated-0002"), 201), "$.transactionId");
        assertThat(notify("2222222", later, LIVE)).as("too late for the old secret").isEqualTo("invalid signature");
        assertThat(notify("2222222", later, "a-new-live-secret-efgh")).isEqualTo("ACTIVATED");
    }

    @Test
    void aSandboxPaymentNeverOpensAPlanOnceLive() throws Exception {
        save(0, Map.of("sandbox", true, "merchantId", "1211149", "merchantSecret", "sandbox-secret-1"), 200);
        String planId = plan("sandboxed", 1, 450000, "LKR", true);
        String tx = read(expect(checkout(student, planId, "sandbox-0001"), 201), "$.transactionId");
        save(version(), Map.of(), 200);
        assertThat(notify("1211149", tx, "sandbox-secret-1")).isEqualTo("invalid signature");
        assertThat(premium(student)).isFalse();
    }

    @Test
    void aSecretIsKeptOnlyForTheSameMerchant() throws Exception {
        save(0, Map.of(), 200);
        long v = version();
        save(v, Map.of("merchantSecret", "", "enabled", false), 200);
        assertThat((String) read(save(version(), Map.of("merchantSecret", "", "merchantId", "3333333"), 400), "$.errors[0].field"))
                .isEqualTo("merchantSecret");
        assertThat((String) read(save(version(), Map.of("merchantSecret", "", "sandbox", true), 400), "$.errors[0].field"))
                .isEqualTo("merchantSecret");
        save(v, Map.of(), 409);
        assertThat((String) read(save(version(), Map.of("merchantId", "12"), 400), "$.errors[0].field")).isEqualTo("merchantId");
    }

    @Test
    void switchingOffStopsCheckoutAndRemovingGoesBackToTheServer() throws Exception {
        save(0, Map.of("enabled", false), 200);
        String planId = plan("off", 1, 450000, "LKR", true);
        expect(checkout(student, planId, "off-00000001"), 503);
        MockHttpServletResponse removed = expect(call(delete(URL), ADMIN, null), 200);
        assertThat((String) read(removed, "$.provider")).isEqualTo("TEST");
        assertThat((String) read(expect(checkout(student, planId, "off-00000002"), 201), "$.provider")).isEqualTo("TEST");
        expect(call(get(URL), student, null), 403);
    }
}
