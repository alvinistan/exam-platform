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
import java.util.UUID;
import java.util.function.Function;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A stand-in for identity-service's token endpoint ({@code /oauth2/token}), catalog-service's AI drafts endpoint
 * ({@code /internal/ai-drafts}) and the admin create endpoints the book autopilot uses ({@code /api/admin/catalog/…}:
 * each answers 201 with a new id). By default drafts are accepted (one question per draft id); tests can replace the
 * answers and see every request.
 */
public final class FakeCatalog {

    public record Request(String path, String authorization, String body, JsonNode json) {
    }

    public record Reply(int status, String body) {
    }

    public static final String SECRET = "test-knowledge-client-secret";
    private static final JsonMapper JSON = JsonMapper.shared();
    private static final HttpServer SERVER = start();
    private static final List<Request> REQUESTS = Collections.synchronizedList(new ArrayList<>());
    private static volatile Function<Request, Reply> drafts;
    private static volatile Function<Request, Reply> admin;
    private static volatile Function<Request, Reply> lessons;

    private FakeCatalog() {
    }

    public static String base() {
        return "http://127.0.0.1:" + SERVER.getAddress().getPort();
    }

    public static void reset() {
        REQUESTS.clear();
        drafts = null;
        admin = null;
        lessons = null;
    }

    public static List<Request> requests() {
        synchronized (REQUESTS) {
            return List.copyOf(REQUESTS);
        }
    }

    public static List<Request> drafts() {
        return requests().stream().filter(r -> r.path().equals("/internal/ai-drafts")).toList();
    }

    public static void answerDrafts(Function<Request, Reply> reply) {
        drafts = reply;
    }

    /** Replaces the answer to the admin create endpoints (return null to give the default). */
    public static void answerAdmin(Function<Request, Reply> reply) {
        admin = reply;
    }

    /**
     * Replaces the answer of content-service's lesson admin endpoints ({@code /api/admin/lessons/…}), which knowledge
     * packages call to create chapters and subtopics. By default they answer 200 with nothing created.
     */
    public static void answerLessons(Function<Request, Reply> reply) {
        lessons = reply;
    }

    public static List<Request> lessons() {
        return requests().stream().filter(r -> r.path().startsWith("/api/admin/lessons/")).toList();
    }

    public static List<Request> admin(String what) {
        return requests().stream().filter(r -> r.path().equals("/api/admin/catalog/" + what)).toList();
    }

    private static HttpServer start() {
        try {
            HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            s.createContext("/", FakeCatalog::handle);
            s.start();
            return s;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void handle(HttpExchange ex) throws IOException {
        String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        String path = ex.getRequestURI().getPath();
        JsonNode json = !body.isBlank() && (path.equals("/internal/ai-drafts") || path.startsWith("/api/admin/catalog/")
                || path.startsWith("/api/admin/lessons/")) ? JSON.readTree(body) : null;
        Request r = new Request(path, ex.getRequestHeaders().getFirst("Authorization"), body, json);
        REQUESTS.add(r);
        Reply reply;
        if (path.equals("/oauth2/token")) {
            reply = new Reply(200, "{\"access_token\": \"catalog-token\", \"token_type\": \"Bearer\", \"expires_in\": 300}");
        } else if (path.equals("/internal/ai-drafts")) {
            Function<Request, Reply> d = drafts;
            reply = d != null ? d.apply(r) : new Reply(201, JSON.writeValueAsString(Map.of(
                    "questionId", UUID.nameUUIDFromBytes(json.path("generatedQuestionId").asString().getBytes()).toString(),
                    "bank", json.path("bank").asString(), "status", "DRAFT", "created", true)));
        } else if (path.startsWith("/api/admin/catalog/") && ex.getRequestMethod().equals("POST")) {
            Function<Request, Reply> a = admin;
            Reply custom = a == null ? null : a.apply(r);
            reply = custom != null ? custom : new Reply(201, JSON.writeValueAsString(Map.of("id", UUID.randomUUID().toString(),
                    "version", 0)));
        } else if (path.startsWith("/api/admin/lessons/")) {
            Function<Request, Reply> l = lessons;
            Reply custom = l == null ? null : l.apply(r);
            reply = custom != null ? custom : ex.getRequestMethod().equals("POST")
                    ? new Reply(200, "{\"created\": 0, \"retitled\": 0, \"unchanged\": 0}") : new Reply(404, "{}");
        } else {
            reply = new Reply(404, "{}");
        }
        byte[] out = reply.body().getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(reply.status(), out.length);
        ex.getResponseBody().write(out);
        ex.close();
    }
}
