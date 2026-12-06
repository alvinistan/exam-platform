package com.leenex.exam.content.lessons;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;

/**
 * Asks subscription-service whether a student's plan unlocks a category's paid chapters (DESIGN §4), with this
 * service's own token (client credentials, scope billing.learning-access, ADR-005). Nothing is cached, so an expired
 * or revoked plan stops access on the next page. Any failure (no secret configured, a timeout, an error) keeps the
 * chapter locked: it fails closed.
 */
@Component
public class LearningAccessClient {

    private static final Logger log = LoggerFactory.getLogger(LearningAccessClient.class);

    /** @param reason null when allowed; NO_PLAN, PLAN_EXCLUDES_LEARNING, or UNAVAILABLE (couldn't ask) */
    public record Decision(boolean allowed, String reason, OffsetDateTime until) {

        static final Decision UNAVAILABLE = new Decision(false, "UNAVAILABLE", null);
    }

    private final RestClient http;
    private final com.leenex.exam.content.support.ServiceToken token;

    public LearningAccessClient(@Value("${content.subscription-url:http://localhost:8085}") String subscriptionUrl,
                                @Value("${content.service-client.timeout:2s}") Duration timeout,
                                com.leenex.exam.content.support.ServiceToken token) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(timeout);
        factory.setReadTimeout(timeout);
        this.http = RestClient.builder().baseUrl(subscriptionUrl).requestFactory(factory).build();
        this.token = token;
    }

    public Decision decide(UUID studentId, UUID categoryId) {
        if (!token.configured()) {
            log.warn("content.service-client.client-secret is not set: paid chapters stay locked");
            return Decision.UNAVAILABLE;
        }
        try {
            try {
                return ask(studentId, categoryId);
            } catch (RestClientResponseException e) {
                if (e.getStatusCode().value() != 401) {
                    throw e;
                }
                token.invalidate(); // keys rotated: one retry with a new token
                return ask(studentId, categoryId);
            }
        } catch (RuntimeException e) {
            log.warn("Learning access check failed, the chapter stays locked: {}", e.getMessage());
            return Decision.UNAVAILABLE;
        }
    }

    private Decision ask(UUID studentId, UUID categoryId) {
        JsonNode body = http.post().uri("/internal/learning-access-decisions")
                .header("Authorization", "Bearer " + token.get()).contentType(MediaType.APPLICATION_JSON)
                .body(Map.of("studentId", studentId, "categoryId", categoryId)).retrieve().body(JsonNode.class);
        if (body == null || body.get("allowed") == null) {
            return Decision.UNAVAILABLE;
        }
        boolean allowed = body.get("allowed").asBoolean();
        JsonNode reason = body.get("reason");
        JsonNode until = body.get("until");
        return new Decision(allowed, allowed ? null : reason == null || reason.isNull() ? "NO_PLAN" : reason.asString(),
                until == null || until.isNull() ? null : OffsetDateTime.parse(until.asString()));
    }
}
