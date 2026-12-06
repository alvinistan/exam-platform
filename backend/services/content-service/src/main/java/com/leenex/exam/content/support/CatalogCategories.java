package com.leenex.exam.content.support;

import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import java.time.Duration;
import java.util.Arrays;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Asks catalog-service, which owns categories (ADR-021 §3), whether a category exists and is active. Only used when
 * Learning is first turned on for a category, so a short outage of catalog-service only delays that one step.
 */
@Component
public class CatalogCategories {

    private record Category(UUID id) {
    }

    private final RestClient catalog;

    public CatalogCategories(@Value("${content.catalog-url:http://localhost:8082}") String catalogUrl) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(2));
        factory.setReadTimeout(Duration.ofSeconds(5));
        this.catalog = RestClient.builder().baseUrl(catalogUrl).requestFactory(factory).build();
    }

    /** True when the category is in the public catalogue (active); throws 503 when catalog-service can't be asked. */
    public boolean isActive(UUID categoryId) {
        Category[] all;
        try {
            all = catalog.get().uri("/api/categories").retrieve().body(Category[].class);
        } catch (RestClientException e) {
            all = null;
        }
        if (all == null) {
            throw new ApiException(ProblemCode.SERVICE_UNAVAILABLE,
                    "Couldn't check the category with the exam catalogue. Try again in a minute.");
        }
        return Arrays.stream(all).anyMatch(c -> categoryId.equals(c.id()));
    }
}
