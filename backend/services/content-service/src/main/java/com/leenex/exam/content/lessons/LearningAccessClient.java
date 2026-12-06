package com.leenex.exam.content.lessons;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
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
    private final String tokenUri;
    private final String clientId;
    private final String clientSecret;
    private final Clock clock;
    private String token;
    private Instant renewAt = Instant.EPOCH;

    public LearningAccessClient(@Value("${content.subscription-url:http://localhost:8085}") String subscriptionUrl,
                                @Value("${content.service-client.token-uri:http://localhost:8081/oauth2/token}") String tokenUri,
                                @Value("${content.service-client.client-id:content-service}") String clientId,
                                @Value("${content.service-client.client-secret:}") String clientSecret,
                                @Value("${content.service-client.timeout:2s}") Duration timeout, Clock clock) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(timeout);
        factory.setReadTimeout(timeout);
        this.http = RestClient.builder().baseUrl(subscriptionUrl).requestFactory(factory).build();
        this.tokenUri = tokenUri;
        this.clientId = clientId;
        this.clientSecret = clientSecret;
        this.clock = clock;
    }

    public Decision decide(UUID studentId, UUID categoryId) {
        if (clientSecret == null || clientSecret.isBlank()) {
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
                invalidate(); // keys rotated: one retry with a new token
                return ask(studentId, categoryId);
            }
        } catch (RuntimeException e) {
            log.warn("Learning access check failed, the chapter stays locked: {}", e.getMessage());
            return Decision.UNAVAILABLE;
        }
    }

    private Decision ask(UUID studentId, UUID categoryId) {
        JsonNode body = http.post().uri("/internal/learning-access-decisions")
                .header("Authorization", "Bearer " + token()).contentType(MediaType.APPLICATION_JSON)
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

    private synchronized String token() {
        if (token != null && clock.instant().isBefore(renewAt)) {
            return token;
        }
        String basic = Base64.getEncoder().encodeToString((URLEncoder.encode(clientId, StandardCharsets.UTF_8) + ":"
                + URLEncoder.encode(clientSecret, StandardCharsets.UTF_8)).getBytes(StandardCharsets.UTF_8));
        JsonNode body = http.post().uri(java.net.URI.create(tokenUri)).header("Authorization", "Basic " + basic)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body("grant_type=client_credentials&scope=billing.learning-access").retrieve()
                .onStatus(HttpStatusCode::isError, (req, res) -> {
                    throw new RestClientException("service token refused: HTTP " + res.getStatusCode().value());
                })
                .body(JsonNode.class);
        if (body == null || body.get("access_token") == null) {
            throw new RestClientException("service token missing");
        }
        token = body.get("access_token").asString();
        long lifetime = body.get("expires_in") == null ? 300 : body.get("expires_in").asLong();
        renewAt = clock.instant().plusSeconds(Math.max(10, lifetime - 60));
        return token;
    }

    private synchronized void invalidate() {
        token = null;
    }
}
