package com.leenex.exam.content.documents;

import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads a lesson generation request from knowledge-service (Learning Phase 8) with the signed-in admin's own token,
 * so only someone who may see the request can use its output. The request is the evidence that output in a draft came
 * from AI, with which prompt, model and knowledge; content-service never takes that from the browser.
 */
@Component
public class KnowledgeClient {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeClient.class);

    private final URI base;
    private final Duration timeout;
    private final JsonMapper json;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();

    public KnowledgeClient(@Value("${content.knowledge-url:http://localhost:8086}") URI base,
                           @Value("${content.knowledge-timeout:10s}") Duration timeout, JsonMapper json) {
        this.base = base;
        this.timeout = timeout;
        this.json = json;
    }

    public JsonNode generation(String bearer, UUID requestId) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(base.toString().replaceAll("/+$", "")
                        + "/api/admin/ai/lesson-generations/" + requestId))
                .timeout(timeout).header("Authorization", bearer == null ? "" : bearer).GET().build();
        HttpResponse<String> r;
        try {
            r = http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            log.warn("Call to knowledge-service failed: {}", e.toString());
            throw unavailable();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw unavailable();
        }
        if (r.statusCode() == 200) {
            return json.readTree(r.body());
        }
        if (r.statusCode() == 404) {
            throw new ApiException(ProblemCode.NOT_FOUND, "That generation request doesn't exist.");
        }
        if (r.statusCode() == 401 || r.statusCode() == 403) {
            throw new ApiException(ProblemCode.FORBIDDEN, "You can't use that generation request.");
        }
        log.warn("knowledge-service answered {} for generation {}", r.statusCode(), requestId);
        throw unavailable();
    }

    private static ApiException unavailable() {
        return new ApiException(ProblemCode.SERVICE_UNAVAILABLE, "The AI service didn't answer. Try again in a moment.");
    }
}
