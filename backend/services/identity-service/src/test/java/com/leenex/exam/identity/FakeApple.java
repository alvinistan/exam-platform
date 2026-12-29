package com.leenex.exam.identity;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.ECDSAVerifier;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.Curve;
import com.nimbusds.jose.jwk.ECKey;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.ECKeyGenerator;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Apple's token and key endpoints: checks the signed client secret the way Apple documents it. */
final class FakeApple {

    static final String SERVICES_ID = "com.edubito.web";
    static final String TEAM_ID = "TEAM123456";
    static final String KEY_ID = "KEY1234567";
    static final String ISSUER = "https://appleid.apple.com";

    record Grant(String subject, String email, Object emailVerified, String nonce, String audience) {
    }

    private final RSAKey signing;
    private final ECKey client;
    private final HttpServer server;
    private final Map<String, Grant> grants = new ConcurrentHashMap<>();

    FakeApple() {
        try {
            signing = new RSAKeyGenerator(2048).keyID("apple-test").generate();
            client = new ECKeyGenerator(Curve.P_256).generate();
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        server.createContext("/keys", ex -> FakeGoogle.respond(ex, 200, new JWKSet(signing.toPublicJWK()).toString()));
        server.createContext("/token", this::token);
        server.start();
    }

    String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    /** What the .p8 file holds. */
    String privateKey() {
        try {
            return "-----BEGIN PRIVATE KEY-----\n" + Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII))
                    .encodeToString(client.toECPrivateKey().getEncoded()) + "\n-----END PRIVATE KEY-----\n";
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    void willGrant(String code, Grant grant) {
        grants.put(code, grant);
    }

    private boolean genuine(String secret) {
        try {
            SignedJWT jwt = SignedJWT.parse(secret);
            JWTClaimsSet c = jwt.getJWTClaimsSet();
            Duration life = Duration.between(c.getIssueTime().toInstant(), c.getExpirationTime().toInstant());
            return jwt.verify(new ECDSAVerifier(client.toPublicJWK())) && KEY_ID.equals(jwt.getHeader().getKeyID())
                    && TEAM_ID.equals(c.getIssuer()) && SERVICES_ID.equals(c.getSubject())
                    && c.getAudience().contains(ISSUER) && c.getExpirationTime().after(new Date())
                    && life.compareTo(Duration.ofDays(182)) < 0;
        } catch (Exception e) {
            return false;
        }
    }

    private void token(HttpExchange ex) throws IOException {
        Map<String, String> form = FakeGoogle.parseForm(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
        if (!SERVICES_ID.equals(form.get("client_id")) || !genuine(form.getOrDefault("client_secret", ""))) {
            FakeGoogle.respond(ex, 400, "{\"error\":\"invalid_client\"}");
            return;
        }
        Grant grant = grants.remove(form.getOrDefault("code", ""));
        if (grant == null) {
            FakeGoogle.respond(ex, 400, "{\"error\":\"invalid_grant\"}");
            return;
        }
        try {
            Instant now = Instant.now();
            SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(signing.getKeyID()).build(),
                    new JWTClaimsSet.Builder().issuer(ISSUER).audience(grant.audience()).subject(grant.subject())
                            .issueTime(Date.from(now)).expirationTime(Date.from(now.plusSeconds(600)))
                            .claim("email", grant.email()).claim("email_verified", grant.emailVerified())
                            .claim("nonce", grant.nonce()).build());
            jwt.sign(new RSASSASigner(signing));
            FakeGoogle.respond(ex, 200, "{\"access_token\":\"a\",\"token_type\":\"Bearer\",\"expires_in\":3600,\"id_token\":\""
                    + jwt.serialize() + "\"}");
        } catch (Exception e) {
            FakeGoogle.respond(ex, 500, "{}");
        }
    }
}
