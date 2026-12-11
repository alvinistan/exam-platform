package com.leenex.exam.knowledge.ai;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;

/**
 * The Google Gemini API (generateContent, batchEmbedContents, models). The key goes in the {@code x-goog-api-key}
 * header, never in the URL, so it can't end up in a log line. Gemini doesn't report embedding tokens.
 */
final class GeminiProvider implements AiProvider {

    private final java.util.function.Supplier<AiProperties.Connection> connections;

    private AiProperties.Connection connection() {
        return connections.get();
    }
    private final HttpJson http;

    /** @param connections read for each call, so a key saved in AI settings applies at once */
    GeminiProvider(java.util.function.Supplier<AiProperties.Connection> connections, java.time.Duration timeout) {
        this.connections = connections;
        this.http = new HttpJson(timeout, connections.get().name());
    }

    GeminiProvider(AiProperties.Connection connection, java.time.Duration timeout) {
        this(() -> connection, timeout);
    }

    @Override
    public Provider provider() {
        return Provider.GEMINI;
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
        return Map.of("x-goog-api-key", connection().apiKey());
    }

    private static String path(String model) {
        return model.startsWith("models/") ? model : "models/" + model;
    }

    @Override
    public List<String> listModels() throws AiCallException {
        JsonNode n = http.get(connection().base() + "/models?pageSize=1000", headers());
        List<String> out = new ArrayList<>();
        for (JsonNode m : n.path("models")) {
            String name = m.path("name").asString("");
            out.add(name.startsWith("models/") ? name.substring(7) : name);
        }
        out.removeIf(String::isBlank);
        out.sort(null);
        return out;
    }

    @Override
    public Embeddings embed(String model, List<String> texts, int dimensions) throws AiCallException {
        List<Object> requests = new ArrayList<>();
        for (String t : texts) {
            requests.add(Map.of("model", path(model), "content", Map.of("parts", List.of(Map.of("text", t))),
                    "outputDimensionality", dimensions));
        }
        JsonNode n = http.post(connection().base() + "/" + path(model) + ":batchEmbedContents", headers(),
                Map.of("requests", requests));
        JsonNode list = n.path("embeddings");
        if (!list.isArray() || list.size() != texts.size()) {
            throw new AiCallException(AiCallException.Kind.BAD_RESPONSE,
                    connection().name() + " returned " + list.size() + " embeddings for " + texts.size() + " texts.");
        }
        List<float[]> vectors = new ArrayList<>();
        for (JsonNode e : list) {
            vectors.add(Vectors.read(e.path("values"), dimensions, connection().name()));
        }
        return new Embeddings(vectors, null);
    }

    @Override
    public Completion complete(String model, CompletionRequest r) throws AiCallException {
        Map<String, Object> config = new LinkedHashMap<>();
        config.put("maxOutputTokens", r.maxOutputTokens());
        if (r.temperature() != null) {
            config.put("temperature", r.temperature());
        }
        if (r.json()) {
            config.put("responseMimeType", "application/json");
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("systemInstruction", Map.of("parts", List.of(Map.of("text", r.system()))));
        body.put("contents", List.of(Map.of("role", "user", "parts", List.of(Map.of("text", r.user())))));
        body.put("generationConfig", config);
        JsonNode n = http.post(connection().base() + "/" + path(model) + ":generateContent", headers(), body);
        StringBuilder text = new StringBuilder();
        for (JsonNode p : n.path("candidates").path(0).path("content").path("parts")) {
            if (p.path("text").isString() && !p.path("thought").asBoolean(false)) {
                text.append(p.path("text").asString());
            }
        }
        if (text.isEmpty()) {
            String reason = n.path("candidates").path(0).path("finishReason").asString("");
            throw new AiCallException(AiCallException.Kind.BAD_RESPONSE,
                    connection().name() + " sent no text" + (reason.isEmpty() ? "." : " (" + reason + ")."));
        }
        JsonNode usage = n.path("usageMetadata");
        return new Completion(text.toString(),
                usage.path("promptTokenCount").isNumber() ? usage.path("promptTokenCount").asInt() : null,
                usage.path("candidatesTokenCount").isNumber() ? usage.path("candidatesTokenCount").asInt() : null);
    }
}
