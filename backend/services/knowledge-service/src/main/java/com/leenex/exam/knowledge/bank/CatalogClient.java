package com.leenex.exam.knowledge.bank;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Sends AI drafts to catalog-service's internal endpoint with this service's own token (client credentials, scope
 * {@code catalog.ai-drafts}). The token is kept in memory and renewed a minute before it expires, or after a 401.
 */
@Component
public class CatalogClient {

    private static final Logger log = LoggerFactory.getLogger(CatalogClient.class);

    /** What catalog made: the question and its bank (MAIN or TRIAL). */
    /** {@code created}: false when the question bank already had this draft (sent before). */
    public record Received(UUID questionId, String bank, boolean created) {
    }

    /** catalog refused the draft (4xx): its message, for the admin. */
    public static final class Refused extends RuntimeException {
        public Refused(String message) {
            super(message);
        }
    }

    /** catalog or identity didn't answer properly; trying again later may work. */
    public static final class Unavailable extends RuntimeException {
        public Unavailable(String message) {
            super(message);
        }
    }

    private final CatalogProperties properties;
    private final JsonMapper json;
    private final Clock clock;
    private final HttpClient http;
    private String token;
    private Instant renewAt = Instant.EPOCH;

    public CatalogClient(CatalogProperties properties, JsonMapper json) {
        this.properties = properties;
        this.json = json;
        this.clock = Clock.systemUTC();
        this.http = HttpClient.newBuilder().connectTimeout(properties.timeout()).build();
    }

    public boolean configured() {
        return properties.configured();
    }

    public Received send(Object draft) {
        HttpResponse<String> r = post(draft);
        if (r.statusCode() == 401) {
            forgetToken();
            r = post(draft);
        }
        if (r.statusCode() == 200 || r.statusCode() == 201) {
            JsonNode body = json.readTree(r.body());
            return new Received(UUID.fromString(body.path("questionId").asString()), body.path("bank").asString(),
                    r.statusCode() == 201);
        }
        String message = message(r.body());
        if (r.statusCode() / 100 == 4) {
            throw new Refused(message == null ? "The question bank refused this question (HTTP " + r.statusCode() + ")."
                    : "The question bank refused this question: " + message);
        }
        log.warn("catalog-service answered HTTP {} to an AI draft", r.statusCode());
        throw new Unavailable("The question bank didn't answer properly. Try again in a moment.");
    }

    private String message(String body) {
        try {
            JsonNode n = json.readTree(body);
            JsonNode first = n.path("errors").path(0);
            if (first.has("message")) {
                return (first.has("field") ? first.path("field").asString() + ": " : "") + first.path("message").asString();
            }
            return n.has("detail") ? n.path("detail").asString() : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private HttpResponse<String> post(Object draft) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(properties.url().toString().replaceAll("/+$", "")
                        + "/internal/ai-drafts"))
                .timeout(properties.timeout())
                .header("Authorization", "Bearer " + token())
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(draft)))
                .build();
        return call(request);
    }

    /** Drops the cached token, e.g. after a 401 (keys rotated); the next call asks identity-service again. */
    public synchronized void forgetToken() {
        token = null;
    }

    private synchronized String token() {
        if (token != null && clock.instant().isBefore(renewAt)) {
            return token;
        }
        String basic = Base64.getEncoder().encodeToString((URLEncoder.encode(properties.clientId(), StandardCharsets.UTF_8)
                + ":" + URLEncoder.encode(properties.clientSecret(), StandardCharsets.UTF_8)).getBytes(StandardCharsets.UTF_8));
        HttpResponse<String> r = call(HttpRequest.newBuilder(properties.tokenUri())
                .timeout(properties.timeout())
                .header("Authorization", "Basic " + basic)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString("grant_type=client_credentials&scope=catalog.ai-drafts"))
                .build());
        if (r.statusCode() != 200) {
            log.warn("identity-service refused this service's token: HTTP {}", r.statusCode());
            throw new Unavailable("This server can't sign in to the question bank. Check KNOWLEDGE_SERVICE_CLIENT_SECRET.");
        }
        JsonNode body = json.readTree(r.body());
        token = body.path("access_token").asString();
        renewAt = clock.instant().plusSeconds(Math.max(10, body.path("expires_in").asLong() - 60));
        return token;
    }

    private HttpResponse<String> call(HttpRequest request) {
        try {
            return http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            log.warn("Call to {} failed: {}", request.uri().getHost(), e.toString());
            throw new Unavailable("The question bank didn't answer. Try again in a moment.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Unavailable("Interrupted.");
        }
    }
}
