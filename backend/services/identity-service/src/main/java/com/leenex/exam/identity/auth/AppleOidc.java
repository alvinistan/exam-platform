package com.leenex.exam.identity.auth;

import com.leenex.exam.identity.config.IdentityProperties;
import com.leenex.exam.identity.settings.AppleClientSecret;
import com.leenex.exam.identity.settings.SignInSettings;
import java.net.URI;
import java.time.Duration;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Sign in with Apple (ADR-024). Like {@link GoogleOidc}, with Apple's differences: the answer comes back as a form POST
 * (required when asking for the name or email), the client secret is a short-lived token signed with the key downloaded
 * from Apple, and the person's name is sent once, by the browser, outside the signed token.
 */
@Component
public class AppleOidc {

    private final IdentityProperties.Apple apple;
    private final SignInSettings settings;
    private final URI redirectUri;
    private final RestClient http;
    private final NimbusJwtDecoder idTokenDecoder;
    private final JsonMapper json;

    public AppleOidc(IdentityProperties properties, SignInSettings settings, JsonMapper json) {
        this.apple = properties.apple();
        this.settings = settings;
        this.json = json;
        this.redirectUri = properties.publicBaseUrl().resolve("/api/auth/apple/callback");
        SimpleClientHttpRequestFactory requests = new SimpleClientHttpRequestFactory();
        requests.setConnectTimeout(Duration.ofSeconds(3));
        requests.setReadTimeout(Duration.ofSeconds(5));
        this.http = RestClient.builder().requestFactory(requests).build();
        this.idTokenDecoder = NimbusJwtDecoder.withJwkSetUri(apple.jwkSetUri().toString())
                .jwsAlgorithm(SignatureAlgorithm.RS256).build();
        OAuth2TokenValidator<Jwt> issuer = jwt -> apple.issuer().equals(jwt.getClaimAsString("iss"))
                ? OAuth2TokenValidatorResult.success() : failure("Unexpected issuer");
        OAuth2TokenValidator<Jwt> audience = jwt -> jwt.getAudience() != null
                && jwt.getAudience().contains(keys().servicesId())
                ? OAuth2TokenValidatorResult.success() : failure("Token was issued for another client");
        this.idTokenDecoder.setJwtValidator(
                new DelegatingOAuth2TokenValidator<>(new JwtTimestampValidator(), issuer, audience));
    }

    public boolean configured() {
        return settings.apple().isPresent();
    }

    private SignInSettings.Apple keys() {
        return settings.apple().orElseThrow(() -> new SignInException("not_configured", "Apple sign-in has no keys"));
    }

    public URI authorizationUrl(LoginRequests.Pending pending) {
        return UriComponentsBuilder.fromUri(apple.authorizationUri())
                .queryParam("client_id", keys().servicesId())
                .queryParam("redirect_uri", redirectUri)
                .queryParam("response_type", "code")
                .queryParam("response_mode", "form_post")
                .queryParam("scope", "name email")
                .queryParam("state", pending.state())
                .queryParam("nonce", pending.nonce())
                .encode().build().toUri();
    }

    /** @param user what Apple's form carried the first time: {@code {"name":{"firstName":…,"lastName":…}}}; not signed */
    public ExternalIdentity exchange(String code, LoginRequests.Pending pending, String user) {
        SignInSettings.Apple keys = keys();
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "authorization_code");
        form.add("code", code);
        form.add("redirect_uri", redirectUri.toString());
        form.add("client_id", keys.servicesId());
        form.add("client_secret", AppleClientSecret.sign(keys, apple.issuer()));
        Map<?, ?> response;
        try {
            response = http.post().uri(apple.tokenUri()).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .accept(MediaType.APPLICATION_JSON).body(form).retrieve().body(Map.class);
        } catch (RestClientException e) {
            throw new SignInException("apple_unavailable", "Token exchange with Apple failed", e);
        }
        if (response == null || !(response.get("id_token") instanceof String token)) {
            throw new SignInException("apple_unavailable", "Apple returned no ID token");
        }
        Jwt jwt;
        try {
            jwt = idTokenDecoder.decode(token);
        } catch (JwtException e) {
            throw new SignInException("invalid_token", "Apple ID token rejected: " + e.getMessage(), e);
        }
        if (!pending.nonce().equals(jwt.getClaimAsString("nonce"))) {
            throw new SignInException("invalid_token", "Apple ID token nonce does not match this sign-in");
        }
        String email = jwt.getClaimAsString("email");
        // Apple has sent this claim both as a boolean and as text
        if (email == null || !"true".equals(String.valueOf((Object) jwt.getClaim("email_verified")))) {
            throw new SignInException("email_unverified", "Apple account email is not verified");
        }
        return new ExternalIdentity(ExternalIdentity.Provider.APPLE, jwt.getSubject(), email, name(user, email), null);
    }

    /** The name is only a label the student can change, so taking it from the browser is harmless. */
    private String name(String user, String email) {
        if (user != null && user.length() <= 2_000) {
            try {
                JsonNode n = json.readTree(user).path("name");
                String full = Stream.of(n.path("firstName").asString(""), n.path("lastName").asString(""))
                        .map(s -> s.replaceAll("\\p{Cntrl}", " ").strip()).filter(s -> !s.isEmpty())
                        .collect(Collectors.joining(" "));
                if (!full.isEmpty()) {
                    return GoogleOidc.truncate(full, 120);
                }
            } catch (JacksonException ignored) {
                // no usable name
            }
        }
        // a hidden address ("x7k2@privaterelay.appleid.com") is no name
        return email.endsWith("@privaterelay.appleid.com") ? "Student"
                : GoogleOidc.truncate(email.substring(0, email.indexOf('@')), 120);
    }

    private static OAuth2TokenValidatorResult failure(String message) {
        return OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token", message, null));
    }
}
