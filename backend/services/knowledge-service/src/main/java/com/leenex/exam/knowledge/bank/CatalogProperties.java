package com.leenex.exam.knowledge.bank;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Where AI drafts are sent (catalog-service) and this service's client for identity's token endpoint (ADR-005).
 * Without a client secret, sending to the question bank is off and says so.
 */
@ConfigurationProperties("knowledge.catalog")
public record CatalogProperties(URI url, URI tokenUri, String clientId, String clientSecret, Duration timeout) {

    public boolean configured() {
        return clientSecret != null && !clientSecret.isBlank() && url != null && tokenUri != null;
    }
}
