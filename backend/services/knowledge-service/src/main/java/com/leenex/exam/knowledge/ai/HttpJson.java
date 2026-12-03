package com.leenex.exam.knowledge.ai;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.Map;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * JSON over HTTPS for the provider adapters. Turns HTTP failures into {@link AiCallException}s with messages that are
 * safe to show (no key, no request text; at most a short part of the provider's own error message).
 */
final class HttpJson {

    private static final JsonMapper JSON = JsonMapper.shared();

    private final HttpClient client;
    private final Duration timeout;
    private final String providerName;

    HttpJson(Duration timeout, String providerName) {
        this.client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NEVER).build();
        this.timeout = timeout;
        this.providerName = providerName;
    }

    JsonNode get(String url, Map<String, String> headers) throws AiCallException {
        return send(builder(url, headers).GET().build());
    }

    JsonNode post(String url, Map<String, String> headers, Object body) throws AiCallException {
        String json;
        try {
            json = JSON.writeValueAsString(body);
        } catch (JacksonException e) {
            throw new AiCallException(AiCallException.Kind.BAD_REQUEST, "The request couldn't be written.");
        }
        return send(builder(url, headers).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json)).build());
    }

    private HttpRequest.Builder builder(String url, Map<String, String> headers) {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(url)).timeout(timeout).header("Accept", "application/json");
        headers.forEach(b::header);
        return b;
    }

    private JsonNode send(HttpRequest request) throws AiCallException {
        HttpResponse<String> response;
        try {
            response = client.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (HttpTimeoutException e) {
            throw new AiCallException(AiCallException.Kind.TIMEOUT, providerName + " didn't answer in time.");
        } catch (IOException e) {
            throw new AiCallException(AiCallException.Kind.PROVIDER_ERROR, providerName + " couldn't be reached.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AiCallException(AiCallException.Kind.TIMEOUT, "The call to " + providerName + " was interrupted.");
        }
        int status = response.statusCode();
        if (status >= 200 && status < 300) {
            try {
                return JSON.readTree(response.body());
            } catch (JacksonException e) {
                throw new AiCallException(AiCallException.Kind.BAD_RESPONSE, providerName + " sent a reply that isn't JSON.");
            }
        }
        String detail = providerMessage(response.body());
        throw switch (status) {
            case 401, 403 -> new AiCallException(AiCallException.Kind.AUTH,
                    providerName + " refused the API key (" + status + "). Check the key in .env." + detail);
            case 404 -> new AiCallException(AiCallException.Kind.NOT_FOUND,
                    providerName + " doesn't know this model or address (404)." + detail);
            case 429 -> new AiCallException(AiCallException.Kind.RATE_LIMITED,
                    providerName + " is limiting requests, or the free quota is used up (429)." + detail);
            default -> status >= 500
                    ? new AiCallException(AiCallException.Kind.PROVIDER_ERROR, providerName + " had an error (" + status + ").")
                    : new AiCallException(AiCallException.Kind.BAD_REQUEST,
                            providerName + " refused the request (" + status + ")." + detail);
        };
    }

    /** The provider's own error message, shortened, if it sent one ({"error": {"message": ...}}). */
    private static String providerMessage(String body) {
        try {
            JsonNode n = JSON.readTree(body == null ? "" : body);
            JsonNode m = n.path("error").path("message");
            if (m.isString()) {
                String s = m.asString().replaceAll("\\s+", " ").strip();
                return s.isEmpty() ? "" : " " + (s.length() > 200 ? s.substring(0, 200) + "…" : s);
            }
        } catch (JacksonException | IllegalArgumentException ignored) {
            // not JSON
        }
        return "";
    }
}
