package com.leenex.exam.identity.settings;

import com.leenex.exam.identity.config.IdentityProperties;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Asks Google or Apple whether they know these keys, by exchanging a made-up code: right keys are told that the code is
 * wrong ({@code invalid_grant}), wrong ones that the client is. It can't see a wrong redirect address in their console.
 */
@Component
class ProviderCheck {

    enum Answer { ACCEPTED, REFUSED, UNKNOWN }

    private final IdentityProperties properties;
    private final RestClient http;

    ProviderCheck(IdentityProperties properties) {
        this.properties = properties;
        // HttpURLConnection can't read the body of a 401 to a POST, and that is how Google says a secret is wrong.
        JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build());
        requests.setReadTimeout(Duration.ofSeconds(8));
        this.http = RestClient.builder().requestFactory(requests).build();
    }

    Answer google(String clientId, String secret) {
        return ask(properties.google().tokenUri(), "/api/auth/google/callback", clientId, secret);
    }

    Answer apple(SignInSettings.Apple keys) {
        return ask(properties.apple().tokenUri(), "/api/auth/apple/callback", keys.servicesId(),
                AppleClientSecret.sign(keys, properties.apple().issuer()));
    }

    private Answer ask(URI tokenUri, String callback, String clientId, String secret) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "authorization_code");
        form.add("code", "settings-check");
        form.add("redirect_uri", properties.publicBaseUrl().resolve(callback).toString());
        form.add("client_id", clientId);
        form.add("client_secret", secret);
        form.add("code_verifier", "settings-check-settings-check-settings-check");
        try {
            Map<?, ?> reply = http.post().uri(tokenUri).contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .accept(MediaType.APPLICATION_JSON).body(form)
                    .exchange((request, response) -> response.bodyTo(Map.class));
            String error = reply == null ? "" : String.valueOf(reply.get("error"));
            return switch (error) {
                case "invalid_grant" -> Answer.ACCEPTED;
                case "invalid_client", "unauthorized_client", "deleted_client" -> Answer.REFUSED;
                default -> Answer.UNKNOWN;
            };
        } catch (RestClientException e) {
            return Answer.UNKNOWN;
        }
    }
}
