package com.leenex.exam.knowledge.autopilot;

import com.leenex.exam.knowledge.bank.CatalogProperties;
import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Creates the catalogue side of an autopilot run (category, subject, exam, modules, topics) through catalog-service's
 * normal admin endpoints, with the signed-in admin's own token, while the admin waits. So the catalogue applies its own
 * rules and permissions, and its audit names the admin. The token is used for this request only and never stored.
 */
@Component
public class CatalogAdmin {

    private static final Logger log = LoggerFactory.getLogger(CatalogAdmin.class);

    private final CatalogProperties properties;
    private final JsonMapper json;
    private final HttpClient http;

    public CatalogAdmin(CatalogProperties properties, JsonMapper json) {
        this.properties = properties;
        this.json = json;
        this.http = HttpClient.newBuilder().connectTimeout(properties.timeout()).build();
    }

    public UUID createCategory(String bearer, String name, String slug) {
        return id(post(bearer, "/api/admin/catalog/categories", Map.of("name", name, "slug", slug,
                "description", "Made by the book autopilot.")));
    }

    public UUID createSubject(String bearer, String title) {
        return id(post(bearer, "/api/admin/catalog/subjects", Map.of("title", title)));
    }

    public UUID createExam(String bearer, String title, String slug, UUID categoryId, UUID subjectId, String description) {
        return id(post(bearer, "/api/admin/catalog/exams", Map.of("title", title, "slug", slug,
                "categoryId", categoryId, "shortDescription", description, "subjectIds", java.util.List.of(subjectId))));
    }

    public UUID createModule(String bearer, UUID subjectId, String title, int order) {
        return id(post(bearer, "/api/admin/catalog/modules", Map.of("subjectId", subjectId, "title", title,
                "displayOrder", order)));
    }

    public UUID createTopic(String bearer, UUID moduleId, String title, int order) {
        return id(post(bearer, "/api/admin/catalog/topics", Map.of("moduleId", moduleId, "title", title,
                "displayOrder", order)));
    }

    private JsonNode post(String bearer, String path, Object body) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(properties.url().toString().replaceAll("/+$", "") + path))
                .timeout(properties.timeout())
                .header("Authorization", bearer)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)))
                .build();
        HttpResponse<String> r;
        try {
            r = http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            log.warn("Call to catalog-service {} failed: {}", path, e.toString());
            throw new ApiException(ProblemCode.SERVICE_UNAVAILABLE, "The exam catalogue didn't answer. Try again in a moment.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApiException(ProblemCode.SERVICE_UNAVAILABLE, "Interrupted.");
        }
        if (r.statusCode() == 200 || r.statusCode() == 201) {
            return json.readTree(r.body());
        }
        String message = message(r.body());
        if (r.statusCode() == 409) {
            throw new ApiException(ProblemCode.CONFLICT, message == null ? "The exam catalogue refused: already in use." : message);
        }
        if (r.statusCode() / 100 == 4) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "The exam catalogue refused "
                    + path.substring(path.lastIndexOf('/') + 1) + (message == null ? "." : ": " + message));
        }
        log.warn("catalog-service answered HTTP {} to {}", r.statusCode(), path);
        throw new ApiException(ProblemCode.SERVICE_UNAVAILABLE, "The exam catalogue didn't answer properly. Try again in a moment.");
    }

    private UUID id(JsonNode body) {
        return UUID.fromString(body.path("id").asString());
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
}
