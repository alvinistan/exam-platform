package com.leenex.exam.knowledge.ai;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/**
 * The OpenAI API (chat completions, embeddings, models), used for OpenAI itself and for any OpenAI-compatible
 * service. OpenAI's own API takes {@code max_completion_tokens}; compatible services usually take {@code max_tokens}.
 */
final class OpenAiProvider implements AiProvider {

    private final Provider provider;
    private final java.util.function.Supplier<AiProperties.Connection> connections;

    private AiProperties.Connection connection() {
        return connections.get();
    }
    private final HttpJson http;

    /** @param connections read for each call, so a key saved in AI settings applies at once */
    OpenAiProvider(Provider provider, java.util.function.Supplier<AiProperties.Connection> connections,
                   java.time.Duration timeout) {
        this.provider = provider;
        this.connections = connections;
        this.http = new HttpJson(timeout, connections.get().name());
    }

    OpenAiProvider(Provider provider, AiProperties.Connection connection, java.time.Duration timeout) {
        this(provider, () -> connection, timeout);
    }

    @Override
    public Provider provider() {
        return provider;
    }

    @Override
    public boolean configured() {
        return connection().configured();
    }

    @Override
    public String displayName() {
        return connection().name();
    }

    private Map<String, String> headers() {
        return Map.of("Authorization", "Bearer " + connection().apiKey());
    }

    @Override
    public List<String> listModels() throws AiCallException {
        JsonNode n = http.get(connection().base() + "/models", headers());
        List<String> out = new ArrayList<>();
        for (JsonNode m : n.path("data")) {
            if (m.path("id").isString()) {
                out.add(m.path("id").asString());
            }
        }
        out.sort(null);
        return out;
    }

    @Override
    public Embeddings embed(String model, List<String> texts, int dimensions) throws AiCallException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("input", texts);
        body.put("dimensions", dimensions);
        body.put("encoding_format", "float");
        JsonNode n = http.post(connection().base() + "/embeddings", headers(), body);
        JsonNode data = n.path("data");
        if (!data.isArray() || data.size() != texts.size()) {
            throw new AiCallException(AiCallException.Kind.BAD_RESPONSE,
                    connection().name() + " returned " + data.size() + " embeddings for " + texts.size() + " texts.");
        }
        float[][] vectors = new float[texts.size()][];
        for (JsonNode d : data) {
            int index = d.path("index").asInt(-1);
            if (index < 0 || index >= texts.size()) {
                throw new AiCallException(AiCallException.Kind.BAD_RESPONSE, connection().name() + " sent an embedding out of order.");
            }
            vectors[index] = Vectors.read(d.path("embedding"), dimensions, connection().name());
        }
        JsonNode tokens = n.path("usage").path("prompt_tokens");
        return new Embeddings(List.of(vectors), tokens.isNumber() ? tokens.asInt() : null);
    }

    @Override
    public Completion complete(String model, CompletionRequest r) throws AiCallException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("messages", List.of(Map.of("role", "system", "content", r.system()),
                Map.of("role", "user", "content", r.user())));
        body.put(provider == Provider.OPENAI ? "max_completion_tokens" : "max_tokens", r.maxOutputTokens());
        if (r.temperature() != null) {
            body.put("temperature", r.temperature());
        }
        if (r.json()) {
            body.put("response_format", Map.of("type", "json_object"));
        }
        JsonNode n = http.post(connection().base() + "/chat/completions", headers(), body);
        JsonNode content = n.path("choices").path(0).path("message").path("content");
        if (!content.isString()) {
            throw new AiCallException(AiCallException.Kind.BAD_RESPONSE, connection().name() + " sent no text.");
        }
        JsonNode usage = n.path("usage");
        return new Completion(content.asString(),
                usage.path("prompt_tokens").isNumber() ? usage.path("prompt_tokens").asInt() : null,
                usage.path("completion_tokens").isNumber() ? usage.path("completion_tokens").asInt() : null);
    }
}
