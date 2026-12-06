package com.leenex.exam.content.support;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.JsonNode;

/**
 * This service's own token from identity-service (client credentials, ADR-005), kept until shortly before it expires.
 * No scope is asked for, so the token carries every scope the client is allowed: billing.learning-access (Phase 5)
 * and catalog.internal (Phase 10, the catalogue's event feed).
 */
@Component
public class ServiceToken {

    private final RestClient http;
    private final String tokenUri;
    private final String clientId;
    private final String clientSecret;
    private final Clock clock;
    private String token;
    private Instant renewAt = Instant.EPOCH;

    public ServiceToken(@Value("${content.service-client.token-uri:http://localhost:8081/oauth2/token}") String tokenUri,
                        @Value("${content.service-client.client-id:content-service}") String clientId,
                        @Value("${content.service-client.client-secret:}") String clientSecret,
                        @Value("${content.service-client.timeout:2s}") Duration timeout, Clock clock) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(timeout);
        factory.setReadTimeout(timeout);
        this.http = RestClient.builder().requestFactory(factory).build();
        this.tokenUri = tokenUri;
        this.clientId = clientId;
        this.clientSecret = clientSecret;
        this.clock = clock;
    }

    /** False when no secret is set: callers then fail closed (paid chapters locked, no catalogue feed). */
    public boolean configured() {
        return clientSecret != null && !clientSecret.isBlank();
    }

    public synchronized String get() {
        if (token != null && clock.instant().isBefore(renewAt)) {
            return token;
        }
        String basic = java.util.Base64.getEncoder().encodeToString((URLEncoder.encode(clientId, StandardCharsets.UTF_8)
                + ":" + URLEncoder.encode(clientSecret, StandardCharsets.UTF_8)).getBytes(StandardCharsets.UTF_8));
        JsonNode body = http.post().uri(URI.create(tokenUri)).header("Authorization", "Basic " + basic)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED).body("grant_type=client_credentials").retrieve()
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

    /** After a 401 (keys rotated): the next call asks for a new token. */
    public synchronized void invalidate() {
        token = null;
    }
}
