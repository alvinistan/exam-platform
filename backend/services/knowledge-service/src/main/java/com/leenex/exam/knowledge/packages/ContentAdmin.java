package com.leenex.exam.knowledge.packages;

import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Creates lesson tree items in content-service (ADR-021) through its normal admin endpoint, with the signed-in admin's
 * own token, like the book autopilot does with the catalogue. content-service applies its own rules; its audit names
 * the admin. The token is used for this request only and never stored.
 */
@Component
public class ContentAdmin {

    private static final Logger log = LoggerFactory.getLogger(ContentAdmin.class);

    public record TreeImported(int created, int retitled, int unchanged) {
    }

    private final URI base;
    private final Duration timeout;
    private final JsonMapper json;
    private final HttpClient http;

    public ContentAdmin(@Value("${knowledge.content.url:http://localhost:8087}") URI base,
                        @Value("${knowledge.content.timeout:20s}") Duration timeout, JsonMapper json) {
        this.base = base;
        this.timeout = timeout;
        this.json = json;
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    }

    public TreeImported importTree(String bearer, UUID categoryId, UUID parentNodeId, List<PackageService.TreeItem> items) {
        java.util.Map<String, Object> body = new java.util.LinkedHashMap<>();
        body.put("parentNodeId", parentNodeId);
        body.put("nodes", items);
        String path = "/api/admin/lessons/categories/" + categoryId + "/tree-import";
        HttpRequest request = HttpRequest.newBuilder(URI.create(base.toString().replaceAll("/+$", "") + path))
                .timeout(timeout)
                .header("Authorization", bearer)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)))
                .build();
        HttpResponse<String> r;
        try {
            r = http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            log.warn("Call to content-service {} failed: {}", path, e.toString());
            throw unavailable();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw unavailable();
        }
        if (r.statusCode() == 200) {
            return json.readValue(r.body(), TreeImported.class);
        }
        if (r.statusCode() >= 400 && r.statusCode() < 500) {
            String detail = "The Learning service refused the chapters.";
            try {
                JsonNode problem = json.readTree(r.body());
                detail = problem.path("detail").asString(detail);
            } catch (RuntimeException ignored) {
                // keep the general message
            }
            ProblemCode code = switch (r.statusCode()) {
                case 404 -> ProblemCode.NOT_FOUND;
                case 409 -> ProblemCode.CONFLICT;
                case 403 -> ProblemCode.FORBIDDEN;
                default -> ProblemCode.VALIDATION_FAILED;
            };
            throw new ApiException(code, detail, Map.of());
        }
        log.warn("content-service {} answered {}", path, r.statusCode());
        throw unavailable();
    }

    private static ApiException unavailable() {
        return new ApiException(ProblemCode.SERVICE_UNAVAILABLE, "The Learning service didn't answer. Try again in a moment.");
    }
}
