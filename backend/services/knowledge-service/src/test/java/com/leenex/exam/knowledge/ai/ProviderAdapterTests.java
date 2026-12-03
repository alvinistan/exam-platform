package com.leenex.exam.knowledge.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.leenex.exam.knowledge.FakeAi;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The provider adapters against a local stand-in: what they send, what they read back, and how failures read. */
class ProviderAdapterTests {

    private static final Duration TIMEOUT = Duration.ofSeconds(5);

    private final AiProvider openai = new OpenAiProvider(Provider.OPENAI,
            new AiProperties.Connection(FakeAi.OPENAI_KEY, FakeAi.base("openai"), "OpenAI"), TIMEOUT);
    private final AiProvider compatible = new OpenAiProvider(Provider.COMPATIBLE,
            new AiProperties.Connection("other-key", FakeAi.base("openai"), "OpenRouter"), TIMEOUT);
    private final AiProvider gemini = new GeminiProvider(
            new AiProperties.Connection(FakeAi.GEMINI_KEY, FakeAi.base("gemini"), "Google Gemini"), TIMEOUT);

    private static final AiProvider.CompletionRequest ASK =
            new AiProvider.CompletionRequest("Follow the rules.", "Evidence: ...", 500, true, null);

    @BeforeEach
    void reset() {
        FakeAi.reset();
    }

    @Test
    void openAiEmbeddingsAskFor768NumbersWithTheKeyInTheHeader() throws Exception {
        AiProvider.Embeddings e = openai.embed("text-embedding-3-small", List.of("cell membrane", "enzymes"), 768);
        assertThat(e.vectors()).hasSize(2).allSatisfy(v -> assertThat(v).hasSize(768));
        assertThat(e.tokensIn()).isPositive();
        FakeAi.Request r = FakeAi.requests().getFirst();
        assertThat(r.path()).isEqualTo("/openai/embeddings");
        assertThat(r.header("Authorization")).isEqualTo("Bearer " + FakeAi.OPENAI_KEY);
        assertThat(r.body().path("model").asString()).isEqualTo("text-embedding-3-small");
        assertThat(r.body().path("dimensions").asInt()).isEqualTo(768);
        assertThat(r.body().path("input").size()).isEqualTo(2);
    }

    @Test
    void openAiAndCompatibleCompletionsUseTheirOwnTokenLimitField() throws Exception {
        AiProvider.Completion c = openai.complete("gpt-test", ASK);
        assertThat(c.text()).isEqualTo("{\"answer\": \"ok\"}");
        assertThat(c.tokensIn()).isEqualTo(1000);
        assertThat(c.tokensOut()).isEqualTo(200);
        compatible.complete("some/model", ASK);
        List<FakeAi.Request> sent = FakeAi.requests();
        assertThat(sent.get(0).body().path("max_completion_tokens").asInt()).isEqualTo(500);
        assertThat(sent.get(0).body().path("response_format").path("type").asString()).isEqualTo("json_object");
        assertThat(sent.get(0).body().path("messages").path(0).path("role").asString()).isEqualTo("system");
        assertThat(sent.get(0).body().has("temperature")).isFalse();
        assertThat(sent.get(1).body().path("max_tokens").asInt()).isEqualTo(500);
        assertThat(sent.get(1).header("Authorization")).isEqualTo("Bearer other-key");
    }

    @Test
    void geminiSendsTheKeyOnlyInAHeaderAndReadsTextAndTokens() throws Exception {
        AiProvider.Embeddings e = gemini.embed("gemini-embedding-test", List.of("photosynthesis"), 768);
        assertThat(e.vectors().getFirst()).hasSize(768);
        assertThat(e.tokensIn()).isNull();
        AiProvider.Completion c = gemini.complete("gemini-test", ASK);
        assertThat(c.tokensIn()).isEqualTo(900);
        assertThat(c.tokensOut()).isEqualTo(100);
        for (FakeAi.Request r : FakeAi.requests()) {
            assertThat(r.path()).doesNotContain(FakeAi.GEMINI_KEY);
            assertThat(r.header("x-goog-api-key")).isEqualTo(FakeAi.GEMINI_KEY);
        }
        List<FakeAi.Request> sent = FakeAi.requests();
        assertThat(sent.get(0).path()).isEqualTo("/gemini/models/gemini-embedding-test:batchEmbedContents");
        assertThat(sent.get(0).body().path("requests").path(0).path("outputDimensionality").asInt()).isEqualTo(768);
        assertThat(sent.get(1).body().path("generationConfig").path("responseMimeType").asString())
                .isEqualTo("application/json");
        assertThat(gemini.listModels()).containsExactly("gemini-embedding-test", "gemini-test");
    }

    @Test
    void aRefusedKeyIsReportedWithoutShowingTheKey() {
        FakeAi.answer("/openai/embeddings",
                r -> new FakeAi.Reply(401, "{\"error\": {\"message\": \"Incorrect API key provided.\"}}"));
        assertThatThrownBy(() -> openai.embed("m", List.of("x"), 768))
                .isInstanceOfSatisfying(AiCallException.class, e -> {
                    assertThat(e.kind()).isEqualTo(AiCallException.Kind.AUTH);
                    assertThat(e.retryable()).isFalse();
                    assertThat(e.getMessage()).contains("Check the key in .env").contains("Incorrect API key")
                            .doesNotContain(FakeAi.OPENAI_KEY);
                });
    }

    @Test
    void aUsedUpFreeQuotaIsRetryableAndAServerErrorHidesItsBody() {
        FakeAi.answer("/gemini/models/g:generateContent", r -> new FakeAi.Reply(429, "{\"error\": {\"message\": \"Quota exceeded\"}}"));
        assertThatThrownBy(() -> gemini.complete("g", ASK)).isInstanceOfSatisfying(AiCallException.class, e -> {
            assertThat(e.kind()).isEqualTo(AiCallException.Kind.RATE_LIMITED);
            assertThat(e.retryable()).isTrue();
            assertThat(e.getMessage()).contains("free quota").contains("Quota exceeded");
        });
        FakeAi.answer("/openai/chat/completions", r -> new FakeAi.Reply(503, "{\"error\": {\"message\": \"internal trace 123\"}}"));
        assertThatThrownBy(() -> openai.complete("gpt-test", ASK)).isInstanceOfSatisfying(AiCallException.class, e -> {
            assertThat(e.retryable()).isTrue();
            assertThat(e.getMessage()).isEqualTo("OpenAI had an error (503).");
        });
    }

    @Test
    void anEmbeddingOfTheWrongSizeIsRefused() {
        FakeAi.answer("/openai/embeddings", r -> new FakeAi.Reply(200,
                "{\"data\": [{\"index\": 0, \"embedding\": [0.1, 0.2]}]}"));
        assertThatThrownBy(() -> openai.embed("small", List.of("x"), 768))
                .isInstanceOfSatisfying(AiCallException.class, e -> {
                    assertThat(e.kind()).isEqualTo(AiCallException.Kind.BAD_RESPONSE);
                    assertThat(e.getMessage()).contains("2 numbers; 768 are needed");
                });
    }

    @Test
    void keysAreNeverPrintedAndOnlyHttpsIsAllowedForRemoteHosts() {
        AiProperties.Connection c = new AiProperties.Connection("fake-secret-for-tests", "http://api.example.com/v1", "X");
        assertThat(c.toString()).doesNotContain("fake-secret-for-tests").contains("(set)");
        assertThatThrownBy(c::base).isInstanceOf(IllegalStateException.class).hasMessageContaining("https");
        assertThat(new AiProperties.Connection("k", "https://api.example.com/v1/", "X").base())
                .isEqualTo("https://api.example.com/v1");
    }

    @Test
    void plainHttpOnlyForHostsTheServerListed() {
        AiProperties props = new AiProperties(null, java.util.Arrays.asList(" Ollama ", "", null),
                null, null, new AiProperties.Connection("k", "http://ollama:11434/v1/", "Ollama"));
        assertThat(props.allowHttpHosts()).containsExactly("ollama");
        assertThat(props.compatible().base()).isEqualTo("http://ollama:11434/v1");
        // the list applies to the named hosts only, never to any other address
        AiProperties other = new AiProperties(null, List.of("ollama"), new AiProperties.Connection("k", "http://api.example.com/v1",
                "X"), null, null);
        assertThatThrownBy(() -> other.openai().base()).isInstanceOf(IllegalStateException.class);
        assertThat(new AiProperties(null, null, null, null, null).openai().base()).isEqualTo("https://api.openai.com/v1");
    }
}
