package com.leenex.exam.knowledge;

import com.leenex.exam.knowledge.jobs.JobContext;
import com.leenex.exam.knowledge.jobs.JobHandler;
import com.leenex.exam.knowledge.jobs.PermanentJobFailure;
import com.leenex.exam.platform.security.TestTokens;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Shared setup for knowledge-service integration tests: one PostgreSQL 16 with pgvector for the whole run (so the
 * Spring context is reused), a stand-in for identity-service's signing keys, and job handlers made for tests.
 * The scheduled worker is switched off so tests drive the queue step by step.
 */
@SpringBootTest(properties = {
    "knowledge.materials.max-file-size=1MB",
    "knowledge.documents.ocr.enabled=false",
    "knowledge.jobs.enabled=false",
    "knowledge.jobs.retry-base=0s",
    "knowledge.jobs.max-backoff=0s"})
@AutoConfigureMockMvc
@Import(KnowledgeTestSupport.TestHandlers.class)
public abstract class KnowledgeTestSupport {

    /** Same PostgreSQL major version as production, with pgvector added (production builds it on Alpine). */
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
            DockerImageName.parse("pgvector/pgvector:0.8.1-pg16").asCompatibleSubstituteFor("postgres"));

    /** Stands in for identity-service's JWKS endpoint, publishing the test signing key. */
    static final HttpServer JWKS = startJwks();

    static {
        POSTGRES.start();
    }

    /** Uploaded files go to a fresh folder for each test run. */
    static final Path MATERIALS_DIR = tempDir();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("knowledge.materials.dir", MATERIALS_DIR::toString);
        // AI providers point at a local stand-in; OpenAI and Gemini are "configured", the compatible one isn't.
        registry.add("knowledge.catalog.url", FakeCatalog::base);
        registry.add("knowledge.content.url", FakeCatalog::base);
        registry.add("knowledge.catalog.token-uri", () -> FakeCatalog.base() + "/oauth2/token");
        registry.add("knowledge.catalog.client-secret", () -> FakeCatalog.SECRET);
        registry.add("knowledge.ai.openai.api-key", () -> FakeAi.OPENAI_KEY);
        registry.add("knowledge.ai.openai.base-url", () -> FakeAi.base("openai"));
        registry.add("knowledge.ai.gemini.api-key", () -> FakeAi.GEMINI_KEY);
        registry.add("knowledge.ai.gemini.base-url", () -> FakeAi.base("gemini"));
        registry.add("knowledge.ai.compatible.api-key", () -> "");
        registry.add("knowledge.ai.timeout", () -> "5s");
        registry.add("platform.security.jwks-uri",
                () -> "http://127.0.0.1:" + JWKS.getAddress().getPort() + "/.well-known/jwks.json");
    }

    @Autowired
    protected MockMvc mvc;

    @Autowired
    protected JdbcTemplate jdbc;

    /**
     * Empties the material library and everything built on it, children before parents, so every test class starts
     * clean whatever ran before it.
     */
    protected void cleanLibrary() {
        jdbc.update("DELETE FROM autopilot_run");
        jdbc.update("DELETE FROM generation_request");
        jdbc.update("DELETE FROM paper_extraction");
        jdbc.update("DELETE FROM knowledge_node");
        jdbc.update("DELETE FROM job");
        jdbc.update("DELETE FROM image_annotation");
        jdbc.update("DELETE FROM material_version");
        jdbc.update("DELETE FROM material");
        jdbc.update("DELETE FROM curriculum");
    }

    /** Puts AI settings back to how a new server starts: no models, no task choices, $0 budgets, no usage, no chunks. */
    protected void resetAi() {
        FakeAi.reset();
        FakeCatalog.reset();
        jdbc.update("DELETE FROM ai_provider_key");
        jdbc.update("DELETE FROM lesson_generation_request");
        jdbc.update("DELETE FROM generation_request");
        jdbc.update("DELETE FROM chunk");
        jdbc.update("DELETE FROM ai_usage");
        jdbc.update("DELETE FROM category_setting");
        jdbc.update("UPDATE ai_task_setting SET model_id = NULL, allow_same_provider = false, version = 0");
        jdbc.update("UPDATE ai_budget SET limit_usd = 0, version = 0");
        jdbc.update("DELETE FROM ai_model");
    }

    /** How many times each test handler has run, by job idempotency key. */
    public static final Map<String, AtomicInteger> RUNS = new ConcurrentHashMap<>();

    @TestConfiguration
    static class TestHandlers {

        @Bean
        JobHandler okHandler() {
            return handler("TEST_OK", ctx -> "{\"ok\": true}");
        }

        /** Fails on its first run, succeeds on the second. */
        @Bean
        JobHandler flakyHandler() {
            return handler("TEST_FLAKY", ctx -> {
                if (ctx.attempt() == 1) {
                    throw new IllegalStateException("provider timed out");
                }
                return "{\"ok\": true}";
            });
        }

        @Bean
        JobHandler failingHandler() {
            return handler("TEST_ALWAYS_FAILS", ctx -> {
                throw new IllegalStateException("still broken");
            });
        }

        @Bean
        JobHandler badInputHandler() {
            return handler("TEST_BAD_INPUT", ctx -> {
                throw new PermanentJobFailure("The file is not a PDF.");
            });
        }

        /** Waits: comes back later 3 times (as the book autopilot does), then finishes. */
        @Bean
        JobHandler waitingHandler() {
            return handler("TEST_WAITS", ctx -> {
                if (RUNS.get(ctx.idempotencyKey()).get() <= 3) {
                    throw new com.leenex.exam.knowledge.jobs.ContinueLater(java.time.Duration.ofMinutes(10));
                }
                return "{\"waited\": true}";
            });
        }

        /** Works in 5 steps, reporting progress and stopping early when cancelled. */
        @Bean
        JobHandler stepsHandler() {
            return handler("TEST_STEPS", ctx -> {
                for (int i = 1; i <= 5; i++) {
                    ctx.progress(i, 5);
                    if (ctx.cancelRequested()) {
                        return null;
                    }
                }
                return "{\"steps\": 5}";
            });
        }

        private static JobHandler handler(String type, Body body) {
            return new JobHandler() {
                @Override
                public String type() {
                    return type;
                }

                @Override
                public String run(JobContext context) throws Exception {
                    RUNS.computeIfAbsent(context.idempotencyKey(), k -> new AtomicInteger()).incrementAndGet();
                    return body.run(context);
                }
            };
        }

        interface Body {
            String run(JobContext context) throws Exception;
        }
    }

    private static Path tempDir() {
        try {
            return Files.createTempDirectory("knowledge-materials-");
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static HttpServer startJwks() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            byte[] body = TestTokens.jwksJson().getBytes(StandardCharsets.UTF_8);
            server.createContext("/.well-known/jwks.json", exchange -> {
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
