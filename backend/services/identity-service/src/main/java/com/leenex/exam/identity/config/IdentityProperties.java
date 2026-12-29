package com.leenex.exam.identity.config;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * identity-service settings. Sign-in keys saved by an administrator (ADR-024) come before the ones here.
 *
 * @param publicBaseUrl      where users reach the web app; sign-in redirects back here
 * @param adminBootstrapEmail the verified Google or Apple email that becomes the first administrator, once (FR-ID-04)
 */
@ConfigurationProperties("identity")
public record IdentityProperties(
        @DefaultValue("http://localhost:8088") URI publicBaseUrl,
        String adminBootstrapEmail,
        @DefaultValue Google google,
        @DefaultValue Apple apple,
        @DefaultValue SavedSettings savedSettings,
        @DefaultValue Mail mail,
        @DefaultValue Passwords passwords,
        @DefaultValue Jwt jwt,
        @DefaultValue Refresh refresh,
        Map<String, ServiceClient> serviceClients) {

    /** Clients with a secret; the rest are switched off. Keyed by client ID. */
    public Map<String, ServiceClient> activeServiceClients() {
        if (serviceClients == null) {
            return Map.of();
        }
        Map<String, ServiceClient> active = new java.util.LinkedHashMap<>();
        serviceClients.forEach((id, client) -> {
            if (client != null && client.secret() != null && !client.secret().isBlank()) {
                active.put(id, client);
            }
        });
        return active;
    }

    /**
     * A backend service that may obtain tokens with the client-credentials grant (ADR-005).
     *
     * @param secret shared secret from the environment; blank switches the client off
     * @param scopes what its tokens may carry, for example {@code catalog.internal}
     */
    public record ServiceClient(String secret, List<String> scopes, @DefaultValue("5m") Duration tokenTtl) {
    }

    /** Google OpenID Connect client (web application type). */
    public record Google(
            String clientId,
            String clientSecret,
            @DefaultValue("https://accounts.google.com/o/oauth2/v2/auth") URI authorizationUri,
            @DefaultValue("https://oauth2.googleapis.com/token") URI tokenUri,
            @DefaultValue("https://www.googleapis.com/oauth2/v3/certs") URI jwkSetUri,
            @DefaultValue({"https://accounts.google.com", "accounts.google.com"}) List<String> issuers,
            @DefaultValue("10m") Duration loginTimeout) {

        public boolean configured() {
            return clientId != null && !clientId.isBlank() && clientSecret != null && !clientSecret.isBlank();
        }
    }

    /** Apple's addresses for Sign in with Apple. The keys themselves are saved in Admin. */
    public record Apple(
            @DefaultValue("https://appleid.apple.com/auth/authorize") URI authorizationUri,
            @DefaultValue("https://appleid.apple.com/auth/token") URI tokenUri,
            @DefaultValue("https://appleid.apple.com/auth/keys") URI jwkSetUri,
            @DefaultValue("https://appleid.apple.com") String issuer) {
    }

    /**
     * Keys an administrator saves (ADR-024).
     *
     * @param secretKey encrypts them (32 bytes, base64); when blank, one is made and kept in {@code keyDir}
     * @param ignore    use only the environment's Google keys: the way back in when saved ones lock everybody out
     */
    public record SavedSettings(String secretKey, @DefaultValue("./data/keys") String keyDir,
                                @DefaultValue("false") boolean ignore) {
    }

    /**
     * @param allowPrivateHosts lets the mail server be on this machine or a private network, without encryption: for
     *                          tests and local development only
     */
    public record Mail(@DefaultValue("false") boolean allowPrivateHosts) {
    }

    /**
     * Email with a password.
     *
     * @param registerLinkTtl how long a registration link works
     * @param passwordLinkTtl how long a link to choose a new password works
     * @param maxFailures     wrong passwords for one address before it has to wait
     * @param failureWindow   how long that wait is, from the first wrong one
     * @param maxEmails       messages to one address in {@code emailWindow}
     */
    public record Passwords(@DefaultValue("24h") Duration registerLinkTtl, @DefaultValue("1h") Duration passwordLinkTtl,
                            @DefaultValue("10") int maxFailures, @DefaultValue("15m") Duration failureWindow,
                            @DefaultValue("4") int maxEmails, @DefaultValue("1h") Duration emailWindow,
                            @DefaultValue("11") int bcryptStrength) {
    }

    /**
     * Access tokens.
     *
     * @param signingKeys          JWK set JSON with private EC P-256 keys; the first signs, all are published
     * @param requireConfiguredKey refuse to start without {@code signingKeys} (staging and production)
     */
    public record Jwt(
            String signingKeys,
            @DefaultValue("false") boolean requireConfiguredKey,
            @DefaultValue("15m") Duration accessTokenTtl) {
    }

    /**
     * Refresh tokens.
     *
     * @param reuseGrace a rotated token presented again within this window (two tabs refreshing at once) gets an
     *                   access token without rotation instead of revoking the session
     */
    public record Refresh(
            @DefaultValue("30d") Duration ttl,
            @DefaultValue("30s") Duration reuseGrace) {
    }
}
