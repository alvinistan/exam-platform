package com.leenex.exam.knowledge;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A stand-in for the AI providers' HTTP APIs, at {@code /openai/...} (OpenAI and OpenAI-compatible) and
 * {@code /gemini/...}. By default it answers like the real APIs, with embeddings made from the words of each text (so
 * texts that share words are close). Tests can replace the answer for a path, and see every request received.
 */
public final class FakeAi {

    public record Request(String method, String path, Map<String, List<String>> headers, JsonNode body) {

        public String header(String name) {
            return headers.entrySet().stream().filter(e -> e.getKey().equalsIgnoreCase(name))
                    .map(e -> e.getValue().getFirst()).findFirst().orElse(null);
        }
    }

    public record Reply(int status, String body) {
    }

    private static final JsonMapper JSON = JsonMapper.shared();
    private static final HttpServer SERVER = start();
    private static final List<Request> REQUESTS = Collections.synchronizedList(new ArrayList<>());
    private static final Map<String, Function<Request, Reply>> OVERRIDES = new ConcurrentHashMap<>();

    public static final String OPENAI_KEY = "fake-openai-key-for-tests";
    public static final String GEMINI_KEY = "test-gemini-key-456";

    private FakeAi() {
    }

    public static String base(String provider) {
        return "http://127.0.0.1:" + SERVER.getAddress().getPort() + "/" + provider;
    }

    public static void reset() {
        REQUESTS.clear();
        OVERRIDES.clear();
    }

    public static List<Request> requests() {
        synchronized (REQUESTS) {
            return List.copyOf(REQUESTS);
        }
    }

    /** Replaces the answer for one path (e.g. {@code /openai/embeddings}). */
    public static void answer(String path, Function<Request, Reply> reply) {
        OVERRIDES.put(path, reply);
    }

    private static HttpServer start() {
        try {
            HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            s.createContext("/", FakeAi::handle);
            s.start();
            return s;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void handle(HttpExchange ex) throws IOException {
        byte[] in = ex.getRequestBody().readAllBytes();
        JsonNode body = in.length == 0 ? JSON.createObjectNode() : JSON.readTree(in);
        String path = ex.getRequestURI().getPath();
        Request r = new Request(ex.getRequestMethod(), ex.getRequestURI().toString(), Map.copyOf(ex.getRequestHeaders()), body);
        REQUESTS.add(r);
        Function<Request, Reply> o = OVERRIDES.get(path);
        Reply reply = o != null ? o.apply(r) : defaultReply(path, body);
        byte[] out = reply.body().getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(reply.status(), out.length);
        ex.getResponseBody().write(out);
        ex.close();
    }

    private static Reply defaultReply(String path, JsonNode body) {
        if (path.equals("/openai/embeddings")) {
            List<Map<String, Object>> data = new ArrayList<>();
            int i = 0;
            int tokens = 0;
            for (JsonNode t : body.path("input")) {
                data.add(Map.of("index", i++, "embedding", vector(t.asString(), body.path("dimensions").asInt())));
                tokens += t.asString().length() / 4 + 1;
            }
            return ok(Map.of("data", data, "usage", Map.of("prompt_tokens", tokens)));
        }
        if (path.equals("/openai/chat/completions")) {
            return ok(Map.of("choices", List.of(Map.of("message", Map.of("content", "{\"answer\": \"ok\"}"))),
                    "usage", Map.of("prompt_tokens", 1000, "completion_tokens", 200)));
        }
        if (path.equals("/openai/models")) {
            return ok(Map.of("data", List.of(Map.of("id", "text-embedding-3-small"), Map.of("id", "gpt-test"))));
        }
        if (path.endsWith(":batchEmbedContents")) {
            List<Map<String, Object>> list = new ArrayList<>();
            for (JsonNode r : body.path("requests")) {
                list.add(Map.of("values", vector(r.path("content").path("parts").path(0).path("text").asString(),
                        r.path("outputDimensionality").asInt())));
            }
            return ok(Map.of("embeddings", list));
        }
        if (path.endsWith(":generateContent")) {
            return ok(Map.of("candidates", List.of(Map.of("content", Map.of("parts", List.of(Map.of("text", "{\"answer\": \"ok\"}"))))),
                    "usageMetadata", Map.of("promptTokenCount", 900, "candidatesTokenCount", 100)));
        }
        if (path.equals("/gemini/models")) {
            return ok(Map.of("models", List.of(Map.of("name", "models/gemini-embedding-test"), Map.of("name", "models/gemini-test"))));
        }
        return new Reply(404, "{\"error\": {\"message\": \"No such path " + path + "\"}}");
    }

    /** A bag-of-words vector: each word adds to one of the dimensions, so shared words mean a small distance. */
    public static float[] vector(String text, int dimensions) {
        float[] v = new float[dimensions];
        for (String w : text.toLowerCase().split("[^a-z0-9]+")) {
            if (w.length() > 2) {
                v[Math.floorMod(w.hashCode(), dimensions)] += 1;
            }
        }
        v[dimensions - 1] += 0.01f; // never all zeros
        return v;
    }

    private static Reply ok(Object body) {
        return new Reply(200, JSON.writeValueAsString(body));
    }
}
