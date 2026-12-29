package com.leenex.exam.subscription.finance;

import com.leenex.exam.subscription.billing.PaymentSettings;
import com.leenex.exam.subscription.config.SubscriptionProperties;
import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * PayHere's Refund API: an OAuth token from the API key (App ID and secret), then a refund by PayHere payment id.
 * The token is kept until shortly before it expires. Live keys only work from the domain and IP PayHere whitelisted.
 */
@Component
public class PayHereRefundGateway implements RefundGateway {

    private static final Logger log = LoggerFactory.getLogger(PayHereRefundGateway.class);
    private static final Duration TIMEOUT = Duration.ofSeconds(20);

    private final PaymentSettings settings;
    private final JsonMapper json;
    private final Clock clock;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private String token;
    /** The keys {@link #token} was given for: an administrator may save others at any time. */
    private SubscriptionProperties.PayHere tokenFor;
    private Instant renewAt = Instant.EPOCH;

    public PayHereRefundGateway(PaymentSettings settings, JsonMapper json, Clock clock) {
        this.settings = settings;
        this.json = json;
        this.clock = clock;
    }

    @Override
    public boolean available() {
        return keys().refundApi();
    }

    private SubscriptionProperties.PayHere keys() {
        return settings.inUse().payhere();
    }

    @Override
    public String check(SubscriptionProperties.PayHere keys) {
        try {
            return requestToken(keys).statusCode() == 200 ? null
                    : "PayHere doesn't accept this App ID and App Secret here. Check them, and that this site's domain is allowed.";
        } catch (IOException e) {
            return "PayHere couldn't be asked just now. Try again, or save without checking.";
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "Interrupted while asking PayHere.";
        }
    }

    @Override
    public Result refund(String paymentId, String amount, String description) {
        if (!available()) {
            return new Result(false, null, "PayHere refunds aren't set up (no API key).");
        }
        SubscriptionProperties.PayHere keys = keys();
        try {
            Map<String, String> body = new LinkedHashMap<>();
            body.put("payment_id", paymentId);
            body.put("description", description);
            if (amount != null) {
                body.put("amount", amount);
            }
            HttpResponse<String> response = send(keys, body, false);
            JsonNode reply = json.readTree(response.body());
            if (reply.has("error")) {
                // An expired or revoked token: get a new one once.
                response = send(keys, body, true);
                reply = json.readTree(response.body());
            }
            int status = reply.path("status").asInt(Integer.MIN_VALUE);
            String message = reply.path("msg").asString(reply.path("error_description").asString("No message"));
            if (status == 1) {
                JsonNode data = reply.path("data");
                return new Result(true, data.isNull() || data.isMissingNode() ? null : data.asString(), message);
            }
            log.warn("PayHere refused a refund: status {} ({})", status, message);
            return new Result(false, null, status == -2
                    ? "PayHere refused the API key for this server (check the whitelisted domain and IP)."
                    : "PayHere: " + message);
        } catch (IOException | RuntimeException e) {
            log.warn("PayHere refund request failed", e);
            return new Result(false, null, "Couldn't reach PayHere. Check the payment in PayHere before trying again.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Result(false, null, "Interrupted while contacting PayHere.");
        }
    }

    private HttpResponse<String> send(SubscriptionProperties.PayHere keys, Map<String, String> body, boolean newToken) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(keys.refundUrl())
                .timeout(TIMEOUT)
                .header("Authorization", "Bearer " + token(keys, newToken))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)))
                .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private synchronized String token(SubscriptionProperties.PayHere keys, boolean renew) throws IOException, InterruptedException {
        if (!renew && token != null && keys.equals(tokenFor) && clock.instant().isBefore(renewAt)) {
            return token;
        }
        HttpResponse<String> response = requestToken(keys);
        if (response.statusCode() != 200) {
            throw new IllegalStateException("PayHere refused the API key: HTTP " + response.statusCode());
        }
        JsonNode reply = json.readTree(response.body());
        token = reply.path("access_token").asString();
        tokenFor = keys;
        renewAt = clock.instant().plusSeconds(Math.max(10, reply.path("expires_in").asLong(600) - 60));
        return token;
    }

    private HttpResponse<String> requestToken(SubscriptionProperties.PayHere keys) throws IOException, InterruptedException {
        String basic = Base64.getEncoder()
                .encodeToString((keys.appId() + ":" + keys.appSecret()).getBytes(StandardCharsets.UTF_8));
        HttpRequest request = HttpRequest.newBuilder(keys.tokenUrl())
                .timeout(TIMEOUT)
                .header("Authorization", "Basic " + basic)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString("grant_type=client_credentials"))
                .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
