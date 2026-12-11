package com.leenex.exam.knowledge.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.leenex.exam.knowledge.FakeAi;
import com.leenex.exam.knowledge.KnowledgeTestSupport;
import com.leenex.exam.platform.security.TestTokens;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Provider keys entered in AI settings (ADR-023): checked, encrypted, used first, never shown again. */
class ProviderKeyTests extends KnowledgeTestSupport {

    static final String ADMIN = "Bearer " + TestTokens.admin(UUID.randomUUID());
    static final JsonMapper JSON = JsonMapper.shared();
    static final String SAVED = "sk-saved-key-0000-abcd";

    @Autowired
    KeyVault vault;

    @BeforeEach
    void clean() {
        resetAi();
        jdbc.update("DELETE FROM ai_provider_key_event");
        // the fake OpenAI only lists its models for the key saved here or the .env key
        FakeAi.answer("/openai/models", r -> {
            String auth = r.headers().entrySet().stream().filter(e -> e.getKey().equalsIgnoreCase("Authorization"))
                    .flatMap(e -> e.getValue().stream()).findFirst().orElse("");
            return auth.equals("Bearer " + SAVED) || auth.equals("Bearer " + FakeAi.OPENAI_KEY)
                    ? new FakeAi.Reply(200, "{\"data\": [{\"id\": \"gpt-test\"}]}")
                    : new FakeAi.Reply(401, "{\"error\": {\"message\": \"Incorrect API key\"}}");
        });
    }

    @Test
    void aSavedKeyIsCheckedEncryptedUsedFirstAndNeverShown() throws Exception {
        JsonNode before = openai(JSON.readTree(call(get("/api/admin/ai/providers"), null, 200, ADMIN).getContentAsString()));
        assertThat(before.get("keySource").asString()).isEqualTo("ENVIRONMENT");

        // a key the provider refuses isn't saved
        MockHttpServletResponse refused = call(put("/api/admin/ai/providers/OPENAI/key"),
                Map.of("apiKey", "sk-wrong-key-9999"), 400, ADMIN);
        assertThat(refused.getContentAsString()).contains("The key wasn't saved").doesNotContain("sk-wrong-key-9999");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM ai_provider_key", Integer.class)).isZero();

        String saved = call(put("/api/admin/ai/providers/OPENAI/key"), Map.of("apiKey", SAVED), 200, ADMIN)
                .getContentAsString();
        assertThat(saved).doesNotContain(SAVED).contains("\"keySource\":\"SAVED\"").contains("\"keyHint\":\"abcd\"");
        // stored encrypted, not as text
        byte[] stored = jdbc.queryForObject("SELECT ciphertext FROM ai_provider_key WHERE provider = 'OPENAI'", byte[].class);
        assertThat(new String(stored, StandardCharsets.ISO_8859_1)).doesNotContain("saved-key");
        String all = call(get("/api/admin/ai/providers"), null, 200, ADMIN).getContentAsString();
        assertThat(all).doesNotContain(SAVED).doesNotContain(FakeAi.OPENAI_KEY);

        // the next call to OpenAI uses the saved key
        call(get("/api/admin/ai/providers/OPENAI/models"), null, 200, ADMIN);
        assertThat(FakeAi.requests().getLast().headers().entrySet().stream()
                .filter(e -> e.getKey().equalsIgnoreCase("Authorization")).flatMap(e -> e.getValue().stream()))
                .containsExactly("Bearer " + SAVED);

        // removing it goes back to the server's .env key
        JsonNode removed = JSON.readTree(call(delete("/api/admin/ai/providers/OPENAI/key"), null, 200, ADMIN)
                .getContentAsString());
        assertThat(removed.get("keySource").asString()).isEqualTo("ENVIRONMENT");
        assertThat(removed.get("keyHint").isNull()).isTrue();
        assertThat(jdbc.queryForList("SELECT action || ':' || key_hint FROM ai_provider_key_event ORDER BY id",
                String.class)).containsExactly("SET:abcd", "REMOVED:abcd");
    }

    @Test
    void onlyAdminsSetKeysAndAddressesMustBeSafe() throws Exception {
        call(put("/api/admin/ai/providers/OPENAI/key"), Map.of("apiKey", SAVED), 403,
                "Bearer " + TestTokens.student(UUID.randomUUID()));
        call(put("/api/admin/ai/providers/OPENAI/key"), Map.of("apiKey", "short"), 400, ADMIN);
        // an OpenAI-compatible service needs an https address (saved without checking here)
        call(put("/api/admin/ai/providers/COMPATIBLE/key"),
                Map.of("apiKey", "or-key-123456789", "baseUrl", "http://example.com/v1", "test", false), 400, ADMIN);
        JsonNode ok = JSON.readTree(call(put("/api/admin/ai/providers/COMPATIBLE/key"),
                Map.of("apiKey", "or-key-123456789", "baseUrl", "https://openrouter.ai/api/v1", "name", "OpenRouter",
                        "test", false), 200, ADMIN).getContentAsString());
        assertThat(ok.get("configured").asBoolean()).isTrue();
        assertThat(ok.get("name").asString()).isEqualTo("OpenRouter");
        assertThat(ok.get("baseUrl").asString()).isEqualTo("https://openrouter.ai/api/v1");
    }

    @Test
    void aKeyIsBoundToItsProvider() {
        KeyVault.Sealed s = vault.seal("OPENAI", SAVED);
        assertThat(vault.open("OPENAI", s.ciphertext(), s.nonce())).isEqualTo(SAVED);
        assertThat(vault.open("GEMINI", s.ciphertext(), s.nonce())).isNull();
    }

    private static JsonNode openai(JsonNode list) {
        for (JsonNode n : list) {
            if (n.get("provider").asString().equals("OPENAI")) {
                return n;
            }
        }
        throw new AssertionError(list.toString());
    }

    private MockHttpServletResponse call(AbstractMockHttpServletRequestBuilder<?> request, Object body, int expected, String auth)
            throws Exception {
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(body));
        }
        MockHttpServletResponse r = mvc.perform(request.header("Authorization", auth)).andReturn().getResponse();
        assertThat(r.getStatus()).as(r.getContentAsString()).isEqualTo(expected);
        return r;
    }
}
