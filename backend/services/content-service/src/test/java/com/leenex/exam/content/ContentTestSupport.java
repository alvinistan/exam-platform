package com.leenex.exam.content;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.jayway.jsonpath.JsonPath;
import com.leenex.exam.platform.security.TestTokens;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

/**
 * Shared set-up for content-service tests: a real PostgreSQL 16, a stub for identity-service's keys and for
 * catalog-service's public category list, and request helpers. Tests share one database and start from an empty one.
 */
@SpringBootTest
@AutoConfigureMockMvc
public abstract class ContentTestSupport {

    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:16-alpine");
    /** Categories the catalogue stub reports as active. */
    protected static final Set<UUID> CATALOG = ConcurrentHashMap.newKeySet();
    /** When true the catalogue stub answers 503. */
    protected static volatile boolean catalogDown;
    /** Students whose plan unlocks paid chapters, per the subscription stub (category id → students). */
    protected static final Map<UUID, Set<UUID>> PLANS = new ConcurrentHashMap<>();
    /** When true the subscription stub answers 503. */
    protected static volatile boolean subscriptionDown;
    /** AI generation requests the knowledge-service stub knows (id → its JSON), and the tokens it was asked with. */
    protected static final Map<String, String> GENERATIONS = new ConcurrentHashMap<>();
    protected static final java.util.List<String> GENERATION_TOKENS = java.util.Collections.synchronizedList(
            new java.util.ArrayList<>());
    /** Learning Phase 10: exams (id → admin exam JSON), the subject library (JSON array items) and feed events. */
    protected static final Map<String, String> EXAMS = new ConcurrentHashMap<>();
    protected static final java.util.List<String> SUBJECTS = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
    protected static final java.util.List<String> FEED = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
    /** Learning access decisions the subscription stub answered. */
    protected static final java.util.concurrent.atomic.AtomicInteger DECISIONS = new java.util.concurrent.atomic.AtomicInteger();
    static final HttpServer STUB = startStub();

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void common(DynamicPropertyRegistry registry) {
        String base = "http://127.0.0.1:" + STUB.getAddress().getPort();
        registry.add("platform.security.jwks-uri", () -> base + "/.well-known/jwks.json");
        registry.add("content.catalog-url", () -> base);
        registry.add("content.subscription-url", () -> base);
        registry.add("content.service-client.token-uri", () -> base + "/oauth2/token");
        registry.add("content.service-client.client-secret", () -> "test-secret");
        registry.add("content.media.dir", () -> MEDIA_DIR);
        registry.add("content.knowledge-url", () -> base);
        registry.add("content.catalog-feed.enabled", () -> "false");
        registry.add("content.outbox.visible-after", () -> "0s");
    }

    /** Lesson media files of this test run. */
    protected static final String MEDIA_DIR = System.getProperty("java.io.tmpdir") + "/content-media-test-"
            + UUID.randomUUID();

    protected static final UUID ADMIN_ID = UUID.randomUUID();
    protected static final String ADMIN = TestTokens.admin(ADMIN_ID);
    protected static final UUID STUDENT_ID = UUID.randomUUID();
    protected static final String STUDENT = TestTokens.student(STUDENT_ID);

    @Autowired
    protected MockMvc mvc;
    @Autowired
    protected JdbcTemplate jdbc;
    @Autowired
    protected JsonMapper json;

    @BeforeEach
    void emptyDatabase() {
        // nodes, levels, documents and media cascade (lesson versions past DRAFT only with content.purge set, as the
        // category purge does); the audit log is append-only
        jdbc.execute("DO $$ BEGIN PERFORM set_config('content.purge', 'on', true); "
                + "DELETE FROM category_learning; END $$");
        jdbc.execute("DELETE FROM linked_exam; DELETE FROM feed_cursor; DELETE FROM processed_event; "
                + "DELETE FROM outbox_event");
        EXAMS.clear();
        SUBJECTS.clear();
        FEED.clear();
        CATALOG.clear();
        catalogDown = false;
        PLANS.clear();
        subscriptionDown = false;
        DECISIONS.set(0);
        GENERATIONS.clear();
        GENERATION_TOKENS.clear();
    }

    /** A category the catalogue knows, with Learning turned on and the given levels (chapter level named). */
    protected UUID category(String chapterLevel, String... levelKeys) throws Exception {
        UUID id = UUID.randomUUID();
        CATALOG.add(id);
        call(put("/api/admin/lessons/categories/" + id + "/settings"), ADMIN, Map.of("enabled", true,
                "freeChapterCount", 1, "defaultDisplayMode", "SCROLL", "defaultAccordionSingleOpen", false), 200);
        List<Map<String, String>> levels = java.util.Arrays.stream(levelKeys)
                .map(k -> Map.of("key", k, "name", capital(k), "pluralName", capital(k) + "s")).toList();
        call(put("/api/admin/lessons/categories/" + id + "/levels"), ADMIN, Map.of("levels", levels,
                "chapterLevel", chapterLevel), 200);
        return id;
    }

    /** Creates a node and returns its id. */
    protected UUID node(UUID categoryId, UUID parentId, String title) throws Exception {
        Map<String, Object> body = new java.util.HashMap<>();
        body.put("parentId", parentId);
        body.put("title", title);
        return UUID.fromString(read(call(post("/api/admin/lessons/categories/" + categoryId + "/nodes"), ADMIN, body,
                201), "$.id"));
    }

    /** Sets a node's state (keeping its other fields) and returns the response. */
    protected MockHttpServletResponse state(UUID nodeId, String state, int expectedStatus) throws Exception {
        return update(nodeId, Map.of("state", state), expectedStatus);
    }

    /** Updates a node from its current values with the given changes. */
    protected MockHttpServletResponse update(UUID nodeId, Map<String, Object> changes, int expectedStatus)
            throws Exception {
        Map<String, Object> row = jdbc.queryForMap("SELECT title, slug, description, external_id, state, free_override,"
                + " version FROM learning_node WHERE id = ?", nodeId);
        Map<String, Object> body = new java.util.HashMap<>();
        body.put("version", row.get("version"));
        body.put("title", row.get("title"));
        body.put("slug", row.get("slug"));
        body.put("description", row.get("description"));
        body.put("externalId", row.get("external_id"));
        body.put("state", row.get("state"));
        body.put("freeOverride", row.get("free_override"));
        body.putAll(changes);
        return call(put("/api/admin/lessons/nodes/" + nodeId), ADMIN, body, expectedStatus);
    }

    protected MockHttpServletResponse call(AbstractMockHttpServletRequestBuilder<?> request, String token, Object body,
                                           int expectedStatus) throws Exception {
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        if (body != null) {
            request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        }
        MockHttpServletResponse response = mvc.perform(request).andReturn().getResponse();
        if (expectedStatus < 0) {
            return response; // the caller checks the status
        }
        org.assertj.core.api.Assertions.assertThat(response.getStatus())
                .as("%s %s → %s", request.buildRequest(new org.springframework.mock.web.MockServletContext()).getMethod(),
                        request.buildRequest(new org.springframework.mock.web.MockServletContext()).getRequestURI(),
                        response.getContentAsString())
                .isEqualTo(expectedStatus);
        return response;
    }

    protected MockHttpServletResponse getAs(String path, String token, int expectedStatus) throws Exception {
        return call(get(path), token, null, expectedStatus);
    }

    protected MockHttpServletResponse deleteAs(String path, String token, int expectedStatus) throws Exception {
        return call(delete(path), token, null, expectedStatus);
    }

    protected static <T> T read(MockHttpServletResponse response, String path) throws Exception {
        return JsonPath.read(response.getContentAsString(), path);
    }

    private static String capital(String s) {
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private static HttpServer startStub() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/.well-known/jwks.json", ex -> send(ex, 200, TestTokens.jwksJson()));
            server.createContext("/api/categories", ex -> {
                if (catalogDown) {
                    send(ex, 503, "{}");
                    return;
                }
                send(ex, 200, CATALOG.stream().map(id -> "{\"id\":\"" + id + "\",\"name\":\"C\",\"slug\":\"c\"}")
                        .collect(Collectors.joining(",", "[", "]")));
            });
            server.createContext("/oauth2/token", ex -> {
                boolean basic = String.valueOf(ex.getRequestHeaders().getFirst("Authorization")).startsWith("Basic ");
                send(ex, basic ? 200 : 401, "{\"access_token\":\"service-token\",\"expires_in\":300}");
            });
            server.createContext("/api/admin/ai/lesson-generations/", ex -> {
                GENERATION_TOKENS.add(String.valueOf(ex.getRequestHeaders().getFirst("Authorization")));
                String id = ex.getRequestURI().getPath().replaceAll(".*/", "");
                String body = GENERATIONS.get(id);
                send(ex, body == null ? 404 : 200, body == null ? "{}" : body);
            });
            server.createContext("/api/admin/catalog/exams/", ex -> {
                String id = ex.getRequestURI().getPath().replaceAll(".*/", "");
                String body = EXAMS.get(id);
                boolean admin = String.valueOf(ex.getRequestHeaders().getFirst("Authorization")).equals("Bearer " + ADMIN);
                send(ex, !admin ? 403 : body == null ? 404 : 200, body == null || !admin ? "{}" : body);
            });
            server.createContext("/api/admin/catalog/subjects", ex -> send(ex, 200, String.join(",", SUBJECTS)
                    .transform(s -> "[" + s + "]")));
            server.createContext("/internal/events", ex -> {
                if (!"Bearer service-token".equals(ex.getRequestHeaders().getFirst("Authorization"))) {
                    send(ex, 401, "{}");
                    return;
                }
                long after = Long.parseLong(ex.getRequestURI().getQuery().replaceAll(".*after=(\\d+).*", "$1"));
                List<String> events = new java.util.ArrayList<>();
                synchronized (FEED) {
                    for (int i = (int) after; i < FEED.size(); i++) {
                        events.add(FEED.get(i));
                    }
                }
                send(ex, 200, "[" + String.join(",", events) + "]");
            });
            server.createContext("/internal/learning-access-decisions", ex -> {
                if (subscriptionDown || !"Bearer service-token".equals(ex.getRequestHeaders().getFirst("Authorization"))) {
                    send(ex, 503, "{}");
                    return;
                }
                String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
                UUID student = UUID.fromString(body.replaceAll(".*\"studentId\":\"([0-9a-f-]+)\".*", "$1"));
                UUID category = UUID.fromString(body.replaceAll(".*\"categoryId\":\"([0-9a-f-]+)\".*", "$1"));
                DECISIONS.incrementAndGet();
                boolean allowed = PLANS.getOrDefault(category, Set.of()).contains(student);
                send(ex, 200, allowed ? "{\"allowed\":true,\"reason\":null,\"until\":\"2027-01-01T00:00:00Z\"}"
                        : "{\"allowed\":false,\"reason\":\"NO_PLAN\",\"until\":null}");
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void send(com.sun.net.httpserver.HttpExchange ex, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(bytes);
        }
    }
}
