package com.ankivocab.security;

import java.time.Duration;
import java.util.Base64;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Settings under app.jwt. The application refuses to start without a strong key. */
@ConfigurationProperties("app.jwt")
public record JwtProperties(String secret, Duration lifetime, Duration audioLinkLifetime) {

    private static final int MIN_KEY_BYTES = 32;

    SecretKey key() {
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(secret);
        } catch (IllegalArgumentException e) {
            bytes = new byte[0];
        }
        if (bytes.length < MIN_KEY_BYTES) {
            throw new IllegalStateException(
                    "JWT_SECRET must be at least 32 random bytes in Base64. See .env.example");
        }
        return new SecretKeySpec(bytes, "HmacSHA256");
    }

    /** Leaves the secret out, so it cannot end up in a log. */
    @Override
    public String toString() {
        return "JwtProperties[lifetime=" + lifetime + "]";
    }
}
