package com.leenex.exam.content.practice;

import com.leenex.exam.content.support.ServiceToken;
import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * catalog-service, which owns exams and their topics (Learning Phase 10, decision D3):
 * <ul>
 *   <li>an exam and the topics of its subjects, read with the signed-in admin's own token when they link a subtopic
 *       to exam topics ({@code GET /api/admin/catalog/exams/{id}}, {@code GET /api/admin/catalog/subjects});</li>
 *   <li>the event feed ({@code GET /internal/events}), read with this service's own token to keep linked exams
 *       current.</li>
 * </ul>
 */
@Component
public class CatalogClient {

    private static final Logger log = LoggerFactory.getLogger(CatalogClient.class);

    /** An exam as linking needs it. */
    public record Exam(UUID id, UUID categoryId, String title, String slug, String status, List<String> modes,
                       List<UUID> subjectIds) {
    }

    /** A topic of the exam's subjects. */
    public record Topic(UUID id, String title, String status) {
    }

    public record FeedEvent(long seq, UUID id, String type, OffsetDateTime occurredAt, JsonNode payload) {
    }

    private final URI base;
    private final JsonMapper json;
    private final ServiceToken serviceToken;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

    public CatalogClient(@Value("${content.catalog-url:http://localhost:8082}") URI base, JsonMapper json,
                         ServiceToken serviceToken) {
        this.base = base;
        this.json = json;
        this.serviceToken = serviceToken;
    }

    /** 404 NOT_FOUND when the exam doesn't exist; 503 when catalog-service can't be asked. */
    public Exam exam(String bearer, UUID examId) {
        JsonNode e = get("/api/admin/catalog/exams/" + examId, bearer, "That exam doesn't exist.");
        List<String> modes = new ArrayList<>();
        e.path("modes").forEach(m -> modes.add(m.asString()));
        List<UUID> subjects = new ArrayList<>();
        e.path("subjectIds").forEach(s -> subjects.add(UUID.fromString(s.asString())));
        return new Exam(UUID.fromString(e.get("id").asString()), UUID.fromString(e.get("categoryId").asString()),
                e.get("title").asString(), e.get("slug").asString(), e.get("status").asString(), modes, subjects);
    }

    /** The topics in the given subjects, with their status (ACTIVE or ARCHIVED), from the admin subject library. */
    public List<Topic> topics(String bearer, List<UUID> subjectIds) {
        JsonNode library = get("/api/admin/catalog/subjects", bearer, "The subject library wasn't found.");
        List<Topic> out = new ArrayList<>();
        for (JsonNode subject : library) {
            if (!subjectIds.contains(UUID.fromString(subject.get("id").asString()))) {
                continue;
            }
            for (JsonNode module : subject.path("modules")) {
                for (JsonNode topic : module.path("topics")) {
                    String status = "ARCHIVED".equals(module.path("status").asString())
                            || "ARCHIVED".equals(subject.path("status").asString())
                            ? "ARCHIVED" : topic.path("status").asString();
                    out.add(new Topic(UUID.fromString(topic.get("id").asString()), topic.get("title").asString(),
                            status));
                }
            }
        }
        return out;
    }

    /** Events after {@code seq}, with this service's token; throws when it can't be read (the poller retries). */
    public List<FeedEvent> events(long seq, int limit) {
        String path = "/internal/events?after=" + seq + "&limit=" + limit;
        HttpResponse<String> r = send(path, "Bearer " + serviceToken.get());
        if (r.statusCode() == 401) {
            serviceToken.invalidate();
            r = send(path, "Bearer " + serviceToken.get());
        }
        if (r.statusCode() != 200) {
            throw new IllegalStateException("Catalogue feed answered HTTP " + r.statusCode());
        }
        List<FeedEvent> events = new ArrayList<>();
        for (JsonNode e : json.readTree(r.body())) {
            events.add(new FeedEvent(e.get("seq").asLong(), UUID.fromString(e.get("id").asString()),
                    e.get("type").asString(), OffsetDateTime.parse(e.get("occurredAt").asString()), e.get("payload")));
        }
        return events;
    }

    private JsonNode get(String path, String bearer, String notFound) {
        HttpResponse<String> r;
        try {
            r = send(path, bearer == null ? "" : bearer);
        } catch (IllegalStateException e) {
            log.warn("Call to catalog-service failed: {}", e.getMessage());
            throw unavailable();
        }
        if (r.statusCode() == 200) {
            return json.readTree(r.body());
        }
        if (r.statusCode() == 404) {
            throw new ApiException(ProblemCode.NOT_FOUND, notFound);
        }
        if (r.statusCode() == 401 || r.statusCode() == 403) {
            throw new ApiException(ProblemCode.FORBIDDEN, "The exam catalogue refused the request.");
        }
        log.warn("catalog-service answered {} for {}", r.statusCode(), path);
        throw unavailable();
    }

    private HttpResponse<String> send(String path, String authorization) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(base.toString().replaceAll("/+$", "") + path))
                .timeout(Duration.ofSeconds(10)).header("Authorization", authorization)
                .header("Accept", "application/json").GET().build();
        try {
            return http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new IllegalStateException("catalog-service request failed: " + e, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while calling catalog-service", e);
        }
    }

    private static ApiException unavailable() {
        return new ApiException(ProblemCode.SERVICE_UNAVAILABLE,
                "Couldn't reach the exam catalogue. Try again in a minute.");
    }
}
