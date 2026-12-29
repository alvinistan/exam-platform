package com.leenex.exam.identity.settings;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.interfaces.ECPrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;

/** Apple's client secret: a token signed with the .p8 key (ES256), made fresh for each request and good for 5 minutes. */
public final class AppleClientSecret {

    private AppleClientSecret() {
    }

    public static String sign(SignInSettings.Apple keys, String audience) {
        Instant now = Instant.now();
        SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.ES256).keyID(keys.keyId()).build(),
                new JWTClaimsSet.Builder().issuer(keys.teamId()).subject(keys.servicesId()).audience(audience)
                        .issueTime(Date.from(now)).expirationTime(Date.from(now.plusSeconds(300))).build());
        try {
            jwt.sign(new ECDSASigner(privateKey(keys.privateKey())));
        } catch (JOSEException e) {
            throw new IllegalStateException("The Apple key can't sign.", e);
        }
        return jwt.serialize();
    }

    /** The key in a .p8 file. Throws IllegalArgumentException when it isn't one Apple would give. */
    public static ECPrivateKey privateKey(String pem) {
        String body = pem.replace("-----BEGIN PRIVATE KEY-----", "").replace("-----END PRIVATE KEY-----", "")
                .replaceAll("\\s", "");
        try {
            ECPrivateKey key = (ECPrivateKey) KeyFactory.getInstance("EC")
                    .generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(body)));
            if (key.getParams().getCurve().getField().getFieldSize() != 256) {
                throw new IllegalArgumentException("Not a P-256 key");
            }
            return key;
        } catch (GeneralSecurityException | ClassCastException e) {
            throw new IllegalArgumentException("Not an EC private key", e);
        }
    }
}
